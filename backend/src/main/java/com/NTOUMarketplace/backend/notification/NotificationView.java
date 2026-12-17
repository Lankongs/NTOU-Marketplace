package com.NTOUMarketplace.backend.notification;

import java.time.Instant;

// 通知回應資料，不包含收件會員 ID
public record NotificationView(String id, String type, String title, String content,
        Instant createdAt, Instant readAt, String targetType, String targetId) {
    public static NotificationView from(Notification notification) {
        return new NotificationView(notification.getId(), notification.getType(),
            notification.getTitle(), notification.getContent(), notification.getCreatedAt(),
            notification.getReadAt(), notification.getTargetType(), notification.getTargetId());
    }

    boolean needsSummary() {
        if (!"ORDER".equals(targetType) || targetId == null || targetId.isBlank()) return false;
        if ("ORDER_PLACED".equals(type)) return content == null || !content.contains(" ×");
        return ("PURCHASE_UPDATED".equals(type) || "SALE_UPDATED".equals(type))
                && (content == null || !content.startsWith("商品："));
    }

    NotificationView withSummary(String summary) {
        if (summary == null || !needsSummary()) return this;
        return new NotificationView(id, type, title, "商品：" + summary, createdAt, readAt,
                targetType, targetId);
    }
}
