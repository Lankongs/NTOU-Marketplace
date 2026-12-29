package com.NTOUMarketplace.backend.report;

import java.time.Instant;
import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.order.OrderItem;
import com.NTOUMarketplace.backend.order.ReceiptHolds;
import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.AuctionArchive;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import com.NTOUMarketplace.backend.image.ImageUpload;
import com.NTOUMarketplace.backend.image.PrivateImage;
import jakarta.annotation.PostConstruct;
import jakarta.validation.constraints.*;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.moderation.*;
import com.NTOUMarketplace.backend.notification.Notification;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.domain.Sort.Direction.*;
import static org.springframework.http.HttpStatus.*;

@Service
public class ReportService {
    private final MongoTemplate db;
    private final MemberRepository members;
    private final ReportEligibilityService eligibility;

    public ReportService(MongoTemplate db, MemberRepository members, ReportEligibilityService eligibility) {
        this.db = db;
        this.members = members;
        this.eligibility = eligibility;
    }

    @PostConstruct
    void indexes() {
        db.indexOps(Report.class).createIndex(new Index().on("reporterId", ASC).on("orderId", ASC)
                .on("productId", ASC).unique().partial(PartialIndexFilter.of(where("status").is("PENDING")))
                .named("one_pending_per_relation"));
        db.indexOps(Report.class).createIndex(new Index().on("orderId", ASC).on("status", ASC)
                .named("receipt_cases"));
        db.indexOps(Report.class).createIndex(new Index().on("status", ASC).on("createdAt", DESC));
        db.indexOps(DisciplinaryAction.class).createIndex(new Index().on("memberId", ASC).on("createdAt", DESC));
        db.indexOps(TradingStatus.class).createIndex(new Index().on("status", ASC).on("updatedAt", DESC));
    }

    public record Submission(String orderId, String productId, @NotNull Report.Violation violationType,
            @NotBlank @Size(max=2000) String description, @NotBlank @Size(max=3000) String evidenceText) {}
    public record Review(@NotNull Report.Decision decision, @NotBlank @Size(max=500) String reason) {}
    public record Restore(@NotBlank @Size(max=500) String reason, @NotNull Long version) {}
    public record RelatedProduct(
        String id, String name, String type, String status, Long sellerId,
        String desc, String image, List<String> tags, List<String> shipping,
        Integer price, Integer quantity, Integer startPrice, Integer currentPrice,
        Integer bidIncrement, Instant endTime, Integer bidCount, Long highestBidderId,
        Integer orderUnitPrice, Integer orderQuantity, String orderVariant, boolean deleted) {}

    public long actor(Authentication auth, boolean admin) {
        if (auth == null || !auth.isAuthenticated()) throw new ResponseStatusException(UNAUTHORIZED);
        long id = members.find(auth.getName()).orElseThrow(() -> new ResponseStatusException(UNAUTHORIZED)).id();
        if (members.isAdmin(id) != admin || (admin && auth.getAuthorities().stream()
                .noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority())))) throw new ResponseStatusException(FORBIDDEN);
        return id;
    }

    public List<Report.Violation> eligible(Authentication auth, String orderId, String productId) {
        return eligibility.resolve(actor(auth, false), orderId, productId).types();
    }

    @Transactional(transactionManager="mongoTransactionManager")
    public Report.View submit(Authentication auth, Submission body) {
        return submit(auth, body, List.of());
    }

    @Transactional(transactionManager="mongoTransactionManager")
    public Report.View submit(Authentication auth, Submission body, List<ImageUpload> images) {
        if (images.size() > 3) {
            throw new ResponseStatusException(BAD_REQUEST, "證據圖片最多 3 張。");
        }
        long me = actor(auth, false);
        var relation = eligibility.resolve(me, body.orderId(), body.productId());
        if (!relation.types().contains(body.violationType()) || members.findById(relation.other()).isEmpty()
                || members.isAdmin(relation.other())) throw new ResponseStatusException(FORBIDDEN);
        // 先完成交易資格檢查，附件只隨案件建立，不提供獨立上傳入口。
        String id = UUID.randomUUID().toString();
        var attachments = images.stream().map(image -> new PrivateImage(UUID.randomUUID().toString(),
                "REPORT", id, me, image.contentType(), image.data())).toList();
        var r = db.insert(new Report(id, me, relation.other(), body.violationType(),
                body.productId() == null ? null : relation.reference(),
                body.orderId() == null ? null : relation.reference(), body.description().strip(), body.evidenceText().strip(),
                relation.snapshot(), Instant.now(), "PENDING", null, null, null, null,
                attachments.stream().map(PrivateImage::id).toList()));
        for (var attachment : attachments) db.insert(attachment);
        ReceiptHolds.sync(db, r);
        for (var role : db.find(query(where("role").is("ADMIN")), MemberRepository.Role.class)) {
            notifyMember(role.id(), "REPORT_RECEIVED", "新舉報待審核", "請至案件詳情查閱交易資料與證據。", r.id());
        }
        return r.view();
    }

    // 通知與案件在同一交易寫入，失敗時一併回滾。資料庫內的站內通知即為最終交付。
    private void notifyMember(long id, String type, String title, String text, String ref) {
        db.insert(new Notification(type + ":" + ref + ":" + id, id, type, title, text, Instant.now(),
                type.equals("REPORT_RECEIVED") ? "ADMIN_REPORT" : "REPORT", ref));
    }

    @Transactional(transactionManager="mongoTransactionManager")
    public Report review(Authentication auth, String id, Review body) {
        long admin = actor(auth, true);
        var now = Instant.now();
        boolean reject = body.decision() == Report.Decision.REJECT;
        var r = db.findAndModify(query(where("_id").is(id).and("status").is("PENDING")),
                new Update().set("status", reject ? "REJECTED" : "CONFIRMED")
                        .set("reviewedBy", admin).set("reviewedAt", now)
                        .set("decision", body.decision()).set("reviewReason", body.reason().strip()),
                org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true), Report.class);
        if (r == null) throw new ResponseStatusException(CONFLICT, "案件已處理或不存在");
        if (r.reporterId() == admin || r.reportedMemberId() == admin) throw new ResponseStatusException(FORBIDDEN);
        ReceiptHolds.sync(db, r);
        if (!reject) change(r.reportedMemberId(), admin, r.id(), body.decision().name(), r.reviewReason(), now, null);
        if (r.reporterId() > 0) notifyMember(r.reporterId(), reject ? "REPORT_REJECTED" : "REPORT_CONFIRMED",
                reject ? "舉報已駁回" : "舉報成立", reject ? r.reviewReason() : "案件已由管理員處理。", id);
        return r;
    }

    @Transactional(transactionManager="mongoTransactionManager")
    public TradingStatus restore(Authentication auth, long member, Restore body) {
        long admin = actor(auth, true);
        return change(member, admin, null, "RESTORE", body.reason().strip(), Instant.now(), body.version());
    }

    private TradingStatus change(long member, long admin, String report, String action, String reason,
            Instant now, Long expectedVersion) {
        if (member == admin || members.isAdmin(member) || members.findById(member).isEmpty())
            throw new ResponseStatusException(FORBIDDEN);
        var old = status(member);
        if (expectedVersion != null && old.version() != expectedVersion)
            throw new ResponseStatusException(CONFLICT, "狀態已更新");
        TradingStatus next;
        try { next = old.change(action, admin, report, reason, now); }
        catch (IllegalStateException e) { throw new ResponseStatusException(CONFLICT, e.getMessage()); }
        if ("SUSPEND".equals(action) || "RESTORE".equals(action)) {
            com.NTOUMarketplace.backend.moderation.ListingSuspension.freeze(db, member);
        }
        db.save(next);
        String key = report == null ? "restore-" + member + "-" + next.version() : report;
        db.insert(new DisciplinaryAction(key, member, report == null ? old.sourceReportId() : report,
                action, admin, reason, old.status(), next.status(), now));
        String type = switch (action) {
            case "WARN" -> "MEMBER_WARNED";
            case "SUSPEND" -> "TRADING_SUSPENDED";
            default -> "TRADING_RESTORED";
        };
        String title = switch (action) {
            case "WARN" -> "交易警告";
            case "SUSPEND" -> "已記錄交易停權";
            default -> "交易權限已恢復";
        };
        notifyMember(member, type, title, reason + "（累積警告 " + next.warningCount() + " 次）", key);
        return next;
    }

    public TradingStatus status(long member) {
        var s = db.findById(member, TradingStatus.class);
        return s == null ? TradingStatus.active(member) : s;
    }

    private Query page(Query q, int page, String field) {
        if (page < 0 || page > 100000) throw new ResponseStatusException(BAD_REQUEST);
        return q.with(Sort.by(DESC, field, "_id")).skip(page * 20L).limit(20);
    }

    public List<Report> reports(Long owner, String state, int page) {
        Query q = new Query();
        if (owner != null) q.addCriteria(where("reporterId").is(owner));
        if (state != null) q.addCriteria(where("status").is(state));
        return db.find(page(q, page, "createdAt"), Report.class);
    }

    public String fulfilment(String id) {
        var r = detail(id, null);
        if (r.productId() == null) return "非競標案件";
        var award = db.findById(r.productId(), com.NTOUMarketplace.backend.product.AuctionAward.class);
        if (award == null) return "無正式得標紀錄";
        return award.orderId() == null ? "尚未下單" : "已下單，訂單編號 " + award.orderId();
    }

    // 會員只能看自己的案件，管理員須具備目前有效的審核身分。
    public ResponseEntity<byte[]> image(Authentication auth, String id, String imageId, boolean admin) {
        long me = actor(auth, admin);
        var report = detail(id, admin ? null : me);
        if ((!admin && report.reporterId() != me) || report.reportedMemberId() == me
                || !report.evidenceImageIds().contains(imageId)) throw PrivateImage.missing();
        return PrivateImage.read(db, "REPORT", id, report.reporterId(), imageId);
    }

    public Report detail(String id, Long owner) {
        Query q = query(where("_id").is(id));
        if (owner != null) q.addCriteria(where("reporterId").is(owner));
        var r = db.findOne(q, Report.class);
        if (r == null) throw new ResponseStatusException(NOT_FOUND);
        return r;
    }

    public List<DisciplinaryAction> history(long member, int page) {
        return db.find(page(query(where("memberId").is(member)), page, "createdAt"), DisciplinaryAction.class);
    }

    public List<TradingStatus> suspensions(int page) {
        return db.find(page(query(where("status").is("SUSPENDED")), page, "updatedAt"), TradingStatus.class);
    }

    public List<RelatedProduct> relatedProducts(String id) {
        var r = detail(id, null);
        if (r.productId() != null) {
            Product product = db.findById(r.productId(), Product.class);
            if (product != null) {
                return List.of(fromProduct(product, null));
            }
            var archived = deletedAuction(r.productId());
            if (archived != null) return List.of(fromProduct(archived, null, true));
            var snapshot = r.transactionSnapshot();
            String snapshotName = snapshot != null && snapshot.products() != null && !snapshot.products().isEmpty()
                ? snapshot.products().get(0) : r.productId();
            return List.of(new RelatedProduct(
                r.productId(), snapshotName, "auction", "deleted", null,
                null, null, List.of(), List.of(),
                null, null, null, snapshot != null ? snapshot.amount() : null,
                null, snapshot != null ? snapshot.transactionTime() : null,
                snapshot != null ? snapshot.bidCount() : null,
                snapshot != null ? snapshot.highestBidderId() : null,
                null, null, null, true));
        }
        if (r.orderId() != null) {
            Order order = db.findById(r.orderId(), Order.class);
            if (order != null && order.getItems() != null && !order.getItems().isEmpty()) {
                List<RelatedProduct> result = new ArrayList<>();
                for (OrderItem item : order.getItems()) {
                    Product product = item.getProductId() != null ? db.findById(item.getProductId(), Product.class) : null;
                    if (product != null) {
                        result.add(fromProduct(product, item));
                    } else {
                        var archived = item.isAuction() ? deletedAuction(item.getProductId()) : null;
                        if (archived != null) {
                            result.add(fromProduct(archived, item, true));
                            continue;
                        }
                        result.add(new RelatedProduct(
                            item.getProductId(), item.getName(), item.isAuction() ? "auction" : "direct",
                            "deleted", order.getSellerId(), null, item.getImage(), List.of(), List.of(),
                            item.getUnitPrice(), null, null, null, null, null, null, null,
                            item.getUnitPrice(), item.getQuantity(), item.getVariant(), true));
                    }
                }
                return result;
            }
            var snapshot = r.transactionSnapshot();
            if (snapshot != null && snapshot.products() != null && !snapshot.products().isEmpty()) {
                List<RelatedProduct> result = new ArrayList<>();
                for (String entry : snapshot.products()) {
                    result.add(new RelatedProduct(
                        null, entry, null, "deleted", null, null, null, List.of(), List.of(),
                        null, null, null, null, null, null, null, null, null, null, null, true));
                }
                return result;
            }
        }
        return List.of();
    }

    private Product deletedAuction(String id) {
        if (id == null) return null;
        var past = db.findOne(query(where("productId").is(id).and("deleted").is(true)), AuctionArchive.class);
        return past == null ? null : past.snapshot();
    }

    private static RelatedProduct fromProduct(Product product, OrderItem item) {
        return fromProduct(product, item, false);
    }

    private static RelatedProduct fromProduct(Product product, OrderItem item, boolean deleted) {
        return new RelatedProduct(
            product.getId(), product.getName(), product.getType(), deleted ? "deleted" : product.getStatus(), product.getSellerId(),
            product.getDesc(), product.getImage(),
            product.getTags() != null ? product.getTags() : List.of(),
            product.getShipping() != null ? product.getShipping() : List.of(),
            product.getPrice(), product.getQuantity(), product.getStartPrice(), product.getCurrentPrice(),
            product.getBidIncrement(), product.getEndTime(), product.getBidCount(), product.getHighestBidderId(),
            item != null ? item.getUnitPrice() : null,
            item != null ? item.getQuantity() : null,
            item != null ? item.getVariant() : null,
            deleted);
    }
}
