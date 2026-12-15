package com.NTOUMarketplace.backend.review;

import com.NTOUMarketplace.backend.order.*;
import com.NTOUMarketplace.backend.product.*;
import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.review.Review.*;
import java.util.*;
import java.time.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class ReviewService {
    private final OrderRepository orders;
    private final ProductRepository products;
    private final ReviewRepository reviews;
    private final NotificationService notifications;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ReviewService.class);

    public ReviewService(OrderRepository orders, ProductRepository products,
                         ReviewRepository reviews, NotificationService notifications) {
        this.orders = orders;
        this.products = products;
        this.reviews = reviews;
        this.notifications = notifications;
    }

    static final List<String> SELLER = List.of("商品符合描述","回覆迅速","出貨快速","面交準時","態度友善","包裝完整");
    static final List<String> BUYER = List.of("付款迅速","面交準時","回覆迅速","態度友善","交易順利");
    static final List<String> PRODUCT = List.of("符合描述","保存良好","功能正常","物超所值");
    public record Target(String productId, String name, List<String> options) {}
    public record Ticket(String orderId, Long peer, String role, String title, Instant deadline,
                         boolean open, List<Target> targets, Review saved) {}
    public record Row(String role, String alias, Instant createdAt, Instant updatedAt, Entry entry) {}
    public record Dashboard(List<Ticket> orders, List<Row> received, List<Review> given) {}

    static boolean eligible(Order order, Instant now) {
        Instant done = order.getCompletedAt();
        return "completed".equals(order.getStatus()) && done != null && !now.isBefore(done)
                && now.isBefore(done.plus(Duration.ofDays(30)));
    }

    private Ticket ticket(Order order, Long me, Review saved, Set<String> auctions) {
        boolean buyer = me.equals(order.getBuyerId());
        Long peer = buyer ? order.getSellerId() : order.getBuyerId();
        if ((!buyer && !me.equals(order.getSellerId())) || peer == null || me.equals(peer))
            throw new ResponseStatusException(FORBIDDEN, "無法評價此訂單");
        var targets = new LinkedHashMap<String, Target>();
        var names = new LinkedHashSet<String>();
        for (OrderItem item : order.getItems()) {
            String id = item.getProductId();
            names.add(Objects.toString(item.getName(), "商品"));
            if (buyer && id != null && !item.isAuction() && !auctions.contains(id))
                targets.putIfAbsent(id, new Target(id, item.getName(), PRODUCT));
        }
        targets.put(null, new Target(null, buyer ? "賣家" : "買家", buyer ? SELLER : BUYER));
        Instant done = order.getCompletedAt();
        return new Ticket(order.getId(), peer, buyer ? "SELLER" : "BUYER", String.join("、",names),
                done == null ? null : done.plus(Duration.ofDays(30)), eligible(order,Instant.now()),
                List.copyOf(targets.values()), saved);
    }

    // 直接由訂單的商品 ID 辨識競標，不依賴購物車。舊版直購訂單可能已下架。
    private Set<String> auctions(List<Order> list) {
        var ids = list.stream().flatMap(o -> o.getItems().stream()).map(OrderItem::getProductId)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Set.of();
        return products.findAllById(ids).stream().filter(p -> "auction".equals(p.getType()))
                .map(Product::getId).collect(Collectors.toSet());
    }

    public Dashboard dashboard(Long me) {
        var given = reviews.findByAuthorOrderByCreatedAtDesc(me);
        var indexed = given.stream().collect(Collectors.toMap(Review::orderId,Function.identity()));
        var all = new ArrayList<>(orders.findByBuyerIdOrderByCreatedAtDesc(me));
        all.addAll(orders.findBySellerIdOrderByCreatedAtDesc(me));
        var auctionIds = auctions(all);
        var tickets = all.stream().filter(o -> o.getBuyerId()!=null && o.getSellerId()!=null
                && !o.getBuyerId().equals(o.getSellerId()))
                .map(o -> ticket(o,me,indexed.get(o.getId()),auctionIds)).toList();
        return new Dashboard(tickets, user(me), given);
    }

    // 公開結果只帶被查詢的那一項，不公開同單其他商品及訂單識別碼。
    private List<Row> rows(List<Review> list, String productId) {
        return list.stream().flatMap(r -> r.entries().stream()
                .filter(e -> Objects.equals(productId,e.productId()))
                .map(e -> new Row(productId == null ? r.role() : "PRODUCT", r.alias(),
                        r.createdAt(), r.updatedAt(), e))).toList();
    }
    public List<Row> user(Long id) { return rows(reviews.findByRecipientOrderByCreatedAtDesc(id),null); }
    public List<Row> product(String id) { return rows(reviews.forProduct(id),id); }

    static List<Entry> validate(List<Target> targets, List<Input> inputs) {
        if (inputs == null || inputs.size()!=targets.size())
            throw new ResponseStatusException(BAD_REQUEST,"請填完每項星等");
        var result = new ArrayList<Entry>();
        for (int i=0; i<targets.size(); i++) {
            Target t = targets.get(i);
            Input v = inputs.get(i);
            if (v==null || !Objects.equals(t.productId(),v.productId()) || v.rating()==null
                    || v.rating()<1 || v.rating()>5)
                throw new ResponseStatusException(BAD_REQUEST,"評價對象或星等錯誤");
            String comment = Objects.toString(v.comment(),"").strip();
            List<String> tags = v.tags()==null ? List.of() : v.tags();
            if (comment.length()>500 || tags.size()>3 || new HashSet<>(tags).size()!=tags.size()
                    || tags.stream().anyMatch(s -> s==null || !t.options().contains(s)))
                throw new ResponseStatusException(BAD_REQUEST,"請檢查標籤及文字長度");
            result.add(new Entry(t.productId(),t.name(),v.rating(),comment,List.copyOf(tags)));
        }
        return result;
    }

    public Review submit(String id, Long me, String displayName, Form form) {
        Order order = orders.findVisibleOrderById(id,me)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND,"找不到訂單"));
        String key = order.getId()+":"+me;
        Review old = reviews.findById(key).orElse(null);
        Ticket t = ticket(order, me, old, auctions(List.of(order)));
        if (!t.open()) throw new ResponseStatusException(FORBIDDEN,"尚未完成交易或已超過評價期限");
        if (!Objects.equals(form.version(), old==null ? null : old.version())) throw conflict();
        var entries = validate(t.targets(),form.entries());
        String alias = displayName==null || displayName.isBlank() ? "會員" :
                displayName.substring(0,displayName.offsetByCodePoints(0,1))+"＊＊";
        Instant now = Instant.now();
        if (!eligible(order,now)) throw new ResponseStatusException(FORBIDDEN,"評價已過期");
        Review next = new Review(key,form.version(),order.getId(),me,t.peer(),t.role(),alias,
                old==null ? now : old.createdAt(),old==null ? null : now,entries);
        Review saved;
        try {
            saved = old==null ? reviews.insert(next) : reviews.save(next);
        } catch (DuplicateKeyException | OptimisticLockingFailureException ex) {
            throw conflict();
        }
        if (old==null) {
            try {
                notifications.createNotification(t.peer(),"REVIEW_RECEIVED","收到交易評價",
                        "您收到一則新的交易評價，請至我的評價查看。","REVIEW","received");
            } catch (RuntimeException ex) { log.warn("評價已儲存，通知發送失敗",ex); }
        }
        return saved;
    }
    private ResponseStatusException conflict() {
        return new ResponseStatusException(CONFLICT,"評價已有更新，請重新載入後再試");
    }
}
