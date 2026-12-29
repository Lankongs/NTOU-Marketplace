package com.NTOUMarketplace.backend.admin;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.cart.Cart;
import com.NTOUMarketplace.backend.message.Message;
import com.NTOUMarketplace.backend.moderation.DisciplinaryAction;
import com.NTOUMarketplace.backend.moderation.TradingStatus;
import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.order.OrderNotificationOutbox;
import com.NTOUMarketplace.backend.order.OrderSubmission;
import com.NTOUMarketplace.backend.order.SellerShippingSettings;
import com.NTOUMarketplace.backend.product.AuctionAward;
import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductImage;
import com.NTOUMarketplace.backend.product.ProductImageService;
import com.NTOUMarketplace.backend.image.PrivateImage;
import com.NTOUMarketplace.backend.report.Report;
import com.NTOUMarketplace.backend.review.Review;
import com.NTOUMarketplace.backend.tracking.ProductFollow;
import com.mongodb.client.result.DeleteResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.bson.Document;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * 測試／開發階段專用：管理員刪除一般使用者及其關聯資料。
 * 正式版透過 app.admin.user-deletion.enabled=false 即可完全停用。
 */
@Service
@ConditionalOnProperty(name = "app.admin.user-deletion.enabled", havingValue = "true")
public class AdminUserDeletionService {

    private static final String IMAGE_PATH_PREFIX = "/api/products/images/";

    private final MongoTemplate db;
    private final MemberRepository members;

    public AdminUserDeletionService(MongoTemplate db, MemberRepository members) {
        this.db = db;
        this.members = members;
    }

    public record DeletableMember(long id, String account, String displayName, String schoolEmail, String tradingStatus) {}

    public record DeleteSummary(long memberId, String account, Map<String, Long> deletedCounts) {}

    public List<DeletableMember> listDeletableMembers(String rawQuery) {
        List<Long> adminIds = db.find(query(where("role").is("ADMIN")), MemberRepository.Role.class)
                .stream()
                .map(MemberRepository.Role::id)
                .toList();

        Query q = new Query();
        if (!adminIds.isEmpty()) {
            q.addCriteria(where("_id").nin(adminIds));
        }

        String trimmed = rawQuery == null ? "" : rawQuery.trim();
        if (!trimmed.isEmpty()) {
            Pattern regex = Pattern.compile(Pattern.quote(trimmed), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            List<Criteria> filters = new ArrayList<>();
            filters.add(where("account").regex(regex));
            filters.add(where("displayName").regex(regex));
            filters.add(where("schoolEmail").regex(regex));
            if (trimmed.matches("\\d+")) {
                try {
                    filters.add(where("_id").is(Long.parseLong(trimmed)));
                } catch (NumberFormatException ignored) {
                    // 超過 long 範圍時僅以字串條件比對
                }
            }
            q.addCriteria(new Criteria().orOperator(filters));
        }

        q.with(Sort.by(Sort.Direction.ASC, "_id")).limit(50);
        return db.find(q, MemberRepository.Member.class)
                .stream()
                .map(m -> new DeletableMember(
                        m.id(),
                        m.account(),
                        m.displayName(),
                        m.schoolEmail(),
                        members.isSuspended(m.id()) ? "SUSPENDED" : "ACTIVE"))
                .toList();
    }

    @Transactional(transactionManager = "mongoTransactionManager")
    public DeleteSummary deleteMemberCascade(long adminId, long targetId) {
        MemberRepository.Member target = members.findById(targetId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到指定使用者。"));
        if (targetId == adminId || members.isAdmin(targetId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "不可刪除管理員或目前登入帳號。");
        }

        List<String> ownedProductIds = db.find(query(where("sellerId").is(targetId)), Product.class)
                .stream().map(Product::getId).filter(id -> id != null && !id.isBlank()).toList();
        List<String> relatedOrderIds = db.find(
                        query(new Criteria().orOperator(where("buyerId").is(targetId), where("sellerId").is(targetId))),
                        Order.class)
                .stream().map(Order::getId).filter(id -> id != null && !id.isBlank()).toList();
        List<String> uploadedImageIds = db.find(query(where("uploaderId").is(targetId)), ProductImage.class)
                .stream().map(ProductImage::getId).filter(id -> id != null && !id.isBlank()).toList();

        Map<String, Long> counts = new LinkedHashMap<>();

        counts.put("products", removeCount(query(where("sellerId").is(targetId)), Product.class));
        db.updateMulti(query(where("participantIds").is(targetId)), new Update().pull("participantIds", targetId), Product.class);

        counts.put("product_images", deleteUnreferencedImages(uploadedImageIds));

        counts.put("auction_awards", removeCount(query(orByIds(
                where("buyerId").is(targetId),
                where("sellerId").is(targetId),
                ownedProductIds.isEmpty() ? null : where("_id").in(ownedProductIds))), AuctionAward.class));

        counts.put("orders", removeCount(query(new Criteria().orOperator(
                where("buyerId").is(targetId), where("sellerId").is(targetId))), Order.class));

        counts.put("order_submissions", removeCount(query(where("buyerId").is(targetId)), OrderSubmission.class));

        counts.put("order_notification_outbox", removeCount(query(orByIds(
                where("sellerId").is(targetId),
                relatedOrderIds.isEmpty() ? null : where("orderId").in(relatedOrderIds),
                ownedProductIds.isEmpty() ? null : where("productId").in(ownedProductIds))), OrderNotificationOutbox.class));

        counts.put("carts", removeCount(query(where("userId").is(targetId)), Cart.class));
        if (!ownedProductIds.isEmpty()) {
            db.updateMulti(
                    query(where("items.productId").in(ownedProductIds)),
                    new Update().pull("items", new Document("productId", new Document("$in", ownedProductIds))),
                    Cart.class);
        }

        counts.put("product_follows", removeCount(query(orByIds(
                where("memberId").is(targetId),
                ownedProductIds.isEmpty() ? null : where("productId").in(ownedProductIds))), ProductFollow.class));

        counts.put("reviews", removeCount(query(orByIds(
                where("author").is(targetId),
                where("recipient").is(targetId),
                relatedOrderIds.isEmpty() ? null : where("orderId").in(relatedOrderIds))), Review.class));

        var reportQuery = query(orByIds(
                where("reporterId").is(targetId),
                where("reportedMemberId").is(targetId),
                relatedOrderIds.isEmpty() ? null : where("orderId").in(relatedOrderIds),
                ownedProductIds.isEmpty() ? null : where("productId").in(ownedProductIds)));
        removeAttachments(reportQuery, Report.class, "REPORT");
        counts.put("reports", removeCount(reportQuery, Report.class));

        counts.put("notifications", removeCount(query(where("recipientId").is(targetId)), Notification.class));
        var messageQuery = query(new Criteria().orOperator(
                where("senderId").is(targetId), where("receiverId").is(targetId)));
        removeAttachments(messageQuery, Message.class, "MESSAGE");
        counts.put("messages", removeCount(messageQuery, Message.class));
        counts.put("seller_shipping_settings", removeCount(query(where("_id").is(targetId)), SellerShippingSettings.class));
        counts.put("disciplinary_actions", removeCount(query(where("memberId").is(targetId)), DisciplinaryAction.class));
        counts.put("member_trading_status", removeCount(query(where("_id").is(targetId)), TradingStatus.class));
        counts.put("member_roles", removeCount(query(where("_id").is(targetId)), MemberRepository.Role.class));
        counts.put("members", removeCount(query(where("_id").is(targetId)), MemberRepository.Member.class));

        return new DeleteSummary(targetId, target.account(), counts);
    }

    // 只刪除同一交易內即將移除的案件或對話所擁有的附件。
    private void removeAttachments(org.springframework.data.mongodb.core.query.Query parent, Class<?> type, String ownerType) {
        var ids = db.findDistinct(parent, "_id", type, String.class);
        if (!ids.isEmpty()) db.remove(query(where("ownerType").is(ownerType).and("ownerId").in(ids)), PrivateImage.class);
    }

    private long deleteUnreferencedImages(List<String> uploadedImageIds) {
        if (uploadedImageIds.isEmpty()) return 0L;
        // 與排程共用引用檢查，避免刪除其他商品附圖、訂單或封存紀錄仍使用的圖片。
        List<String> deletableIds = uploadedImageIds.stream()
                .filter(id -> !ProductImageService.referenced(db, IMAGE_PATH_PREFIX + id))
                .toList();
        if (deletableIds.isEmpty()) return 0L;
        return removeCount(query(where("_id").in(deletableIds)), ProductImage.class);
    }

    private static Criteria orByIds(Criteria... candidates) {
        List<Criteria> active = new ArrayList<>();
        for (Criteria c : candidates) {
            if (c != null) active.add(c);
        }
        return active.size() == 1 ? active.get(0) : new Criteria().orOperator(active);
    }

    private long removeCount(Query q, Class<?> entityClass) {
        DeleteResult result = db.remove(q, entityClass);
        return result == null ? 0L : result.getDeletedCount();
    }
}
