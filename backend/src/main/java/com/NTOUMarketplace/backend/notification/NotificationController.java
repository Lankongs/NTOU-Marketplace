package com.NTOUMarketplace.backend.notification;

import java.util.List;
import java.util.HashMap;
import com.NTOUMarketplace.backend.product.AuctionAward;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.order.OrderRepository;
import com.NTOUMarketplace.backend.order.OrderNotificationOutbox;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

// 查詢目前登入會員的通知
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
    private final NotificationService notifications;
    private final MemberRepository members;

    private final OrderNotificationStream orderStream;
    private final OrderRepository orders;
    private final MongoTemplate mongo;

    public NotificationController(NotificationService notifications, MemberRepository members,
            OrderNotificationStream orderStream, OrderRepository orders, MongoTemplate mongo) {
        this.mongo = mongo;
        this.orders = orders;
        this.notifications = notifications;
        this.members = members;
        this.orderStream = orderStream;
    }

    // 只使用登入會員 ID，不接受前端指定收件人
    @GetMapping
    public List<NotificationView> getNotifications(Authentication auth) {
        long memberId = memberId(auth);
        var views = notifications.getNotifications(memberId).stream()
                .map(NotificationView::from).toList();
        var ids = views.stream().filter(NotificationView::needsSummary)
                .map(NotificationView::targetId).distinct().toList();


        var summaries = new HashMap<String, String>();
        for (var order : ids.isEmpty() ? List.<Order>of() : orders.findVisibleSummaries(ids, memberId)) {
            var items = order.getItems();
            if (items == null || items.isEmpty()) continue;
            var first = items.get(0);
            if (first == null || first.getName() == null || first.getQuantity() == null) continue;
            summaries.put(order.getId(), OrderNotificationOutbox.summarize(items));
        }
        var awardedProducts = views.stream().filter(NotificationView::isAwardCheckout)
                .map(NotificationView::targetId).distinct().toList();
        var awardOrders = new HashMap<String, String>();
        if (!awardedProducts.isEmpty()) {
            var query = Query.query(Criteria.where("_id").in(awardedProducts).and("buyerId").is(memberId)
                    .and("orderId").ne(null));
            for (var award : mongo.find(query, AuctionAward.class)) {
                awardOrders.put(award.id(), award.orderId());
            }
        }
        return views.stream()
                .map(view -> view.withSummary(summaries.get(view.targetId())))
                .map(view -> view.withAwardOrder(awardOrders.get(view.targetId())))
                .toList();
    }

    @GetMapping(path = "/order-stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> streamOrders(Authentication auth, HttpServletRequest request) {
        var session = request.getSession(false);
        String sessionId = session == null ? null : session.getId();
        return ResponseEntity.ok()
                .header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .body(orderStream.subscribe(memberId(auth), sessionId));
    }

    // PATCH 請求需通過登入與 CSRF 檢查
    @PatchMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@PathVariable String id, Authentication auth) {
        notifications.markRead(memberId(auth), id);
    }

    // 將自己的通知全部設為已讀，沒有通知也回傳成功
    @PatchMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead(Authentication auth) {
        notifications.markAllRead(memberId(auth));
    }

    private long memberId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        // 根據登入帳號查詢會員，不存在時回傳 401
        var member = members.find(auth.getName()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "會員已不存在，請重新登入。"));
        return member.id();
    }
}
