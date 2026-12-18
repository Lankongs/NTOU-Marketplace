package com.NTOUMarketplace.backend.notification;

import java.time.Instant;
import java.util.List;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

// 提供通知查詢與建立功能
@Service
public class NotificationService {

    private final NotificationRepository notifications;

    public NotificationService(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    // 由後端決定收件會員 ID
    public List<Notification> getNotifications(Long recipientId) {
        validateRecipient(recipientId);

        return notifications
                .findByRecipientIdOrderByCreatedAtDescIdDesc(recipientId);
    }

    // 與訊息共用交易及固定識別碼，通知失敗時讓呼叫端回滾整筆傳送。
    public Notification notifyChatMessage(Long recipientId, Long senderId, String messageId) {
        validateRecipient(recipientId);
        validateRecipient(senderId);
        if (recipientId.equals(senderId)) {
            throw new IllegalArgumentException("不能通知自己傳送的訊息");
        }
        return notifications.insert(new Notification(
                "chat-message:" + required(messageId, "messageId"),
                recipientId,
                NotificationType.CHAT_MESSAGE.name(),
                "收到新訊息",
                "你收到一則新的聊天訊息，請前往聊天室查看。",
                Instant.now(),
                "CHAT",
                senderId.toString()
        ));
    }

    // 原本建立一般通知的方法：保留不變
    public Notification createNotification(
            Long recipientId,
            String type,
            String title,
            String content,
            String targetType,
            String targetId) {

        validateRecipient(recipientId);

        String validType = required(type, "type");
        String validTitle = required(title, "title");
        String validContent = required(content, "content");

        return notifications.insert(new Notification(
                recipientId,
                validType,
                validTitle,
                validContent,
                Instant.now(),
                optional(targetType),
                optional(targetId)
        ));
    }

    // 原本的下單通知方法：保留，避免影響其他模組
    public Notification notifyOrderPlaced(
            Long sellerId,
            String productId,
            String productName) {

        return productNotification(
                sellerId,
                NotificationType.ORDER_PLACED,
                "收到新訂單",
                "你的商品「%s」已有人下單，請查看訂單詳情。",
                productId,
                productName
        );
    }

    // 新增：依訂單 ID 建立防重複的下單通知
    // 同一張訂單只能建立一筆 ORDER_PLACED 通知
    public Notification notifyOrderPlacedOnce(
            Long sellerId,
            String orderId,
            String productId,
            String productName) {

        validateRecipient(sellerId);

        String validOrderId = required(orderId, "orderId");
        String validProductId = required(productId, "productId");
        String validProductName = required(productName, "productName");

        // 同一張訂單永遠使用相同通知 ID
        String notificationId = "order-placed:" + validOrderId;

        // 如果通知已經存在，直接回傳原本的通知
        // 不重新建立，也不改變原本的已讀狀態
        var existing = notifications.findById(notificationId);

        if (existing.isPresent()) {
            return verifyExistingNotification(
                    existing.get(),
                    sellerId,
                    validOrderId
            );
        }

        // 新訂單通知指向訂單詳情，而不是商品詳情
        // 其他商品與競標通知仍然指向 PRODUCT
        Notification notification = new Notification(
                notificationId,
                sellerId,
                NotificationType.ORDER_PLACED.name(),
                "收到新訂單",
                "你的商品「%s」已有人下單，請查看訂單詳情。"
                        .formatted(validProductName),
                Instant.now(),
                "ORDER",
                validOrderId
        );

        try {
            // insert 不會覆蓋已存在的通知
            return notifications.insert(notification);

        } catch (DuplicateKeyException ex) {

            // 兩個請求同時建立相同通知時，
            // 其中一個可能因為相同 ID 而失敗
            Notification saved = notifications.findById(notificationId)
                    .orElseThrow(() -> new IllegalStateException(
                            "通知建立發生衝突，請稍後重試", ex
                    ));

            return verifyExistingNotification(
                    saved,
                    sellerId,
                    validOrderId
            );
        }
    }

    // 確認相同通知 ID 的資料確實屬於正確賣家與訂單
    private Notification verifyExistingNotification(
            Notification notification,
            Long sellerId,
            String orderId) {

        String expectedId = "order-placed:" + orderId;

        if (!expectedId.equals(notification.getId())
                || !sellerId.equals(notification.getRecipientId())
                || !NotificationType.ORDER_PLACED.name()
                        .equals(notification.getType())) {

            throw new IllegalStateException(
                    "訂單通知識別碼與原有通知資料不一致");
        }

        return notification;
    }

    // 原本的出價通知
    public Notification notifyBidPlaced(
            Long sellerId,
            String productId,
            String productName) {

        return productNotification(
                sellerId,
                NotificationType.BID_PLACED,
                "商品有新出價",
                "「%s」有新出價。",
                productId,
                productName
        );
    }

    // 原本的得標通知
    public Notification notifyAuctionWon(
            Long winnerId,
            String productId,
            String productName) {

        return productNotification(
                winnerId,
                NotificationType.AUCTION_WON,
                "恭喜得標",
                "你已得標商品「%s」，請直接前往結帳填寫配送資料。",
                productId,
                productName
        );
    }

    // 原本的競標結束通知
    public Notification notifyAuctionEnded(
            Long sellerId,
            String productId,
            String productName) {

        return productNotification(
                sellerId,
                NotificationType.AUCTION_ENDED,
                "商品競標已結束",
                "你的商品「%s」競標已結束，請查看結果。",
                productId,
                productName
        );
    }

    private Notification productNotification(
            Long recipientId,
            NotificationType type,
            String title,
            String template,
            String productId,
            String productName) {

        return createNotification(
                recipientId,
                type.name(),
                title,
                template.formatted(required(productName, "productName")),
                "PRODUCT",
                required(productId, "productId")
        );
    }

    // 原本的標記已讀功能
    public void markRead(Long recipientId, String id) {
        validateRecipient(recipientId);

        if (id == null || id.isBlank()
                || !notifications.markRead(
                        id, recipientId, Instant.now())) {

            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "找不到通知。"
            );
        }
    }

    // 原本的全部標記已讀功能
    public void markAllRead(Long recipientId) {
        validateRecipient(recipientId);
        notifications.markAllRead(recipientId, Instant.now());
    }

    private void validateRecipient(Long recipientId) {
        if (recipientId == null || recipientId <= 0) {
            throw new IllegalArgumentException(
                    "收件會員 ID 必須大於零");
        }
    }

    private String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    field + " 不可為空白");
        }

        return value.strip();
    }

    private String optional(String value) {
        return value == null || value.isBlank()
                ? null
                : value.strip();
    }
}
