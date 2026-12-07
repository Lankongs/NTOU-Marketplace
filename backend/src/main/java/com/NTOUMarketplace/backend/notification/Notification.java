
package com.NTOUMarketplace.backend.notification;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// 通知資料，收件人使用會員 ID
@Document(collection = "notifications")
public class Notification {

    @Id
    private String id;

    private Long recipientId;
    private String type;
    private String title;
    private String content;
    private Instant createdAt;
    private Instant readAt;
    private String targetType;
    private String targetId;

    // 供 MongoDB 讀取資料使用
    public Notification() {
    }

    // 原本的建構子：保留不變
    // 一般通知由 MongoDB 自動產生 ID
    public Notification(
            Long recipientId,
            String type,
            String title,
            String content,
            Instant createdAt,
            String targetType,
            String targetId) {

        this.recipientId = recipientId;
        this.type = type;
        this.title = title;
        this.content = content;
        this.createdAt = createdAt;
        this.targetType = targetType;
        this.targetId = targetId;
    }

    // 新增：允許由後端指定通知 ID
    // 用於訂單通知的防重複處理
    public Notification(
            String id,
            Long recipientId,
            String type,
            String title,
            String content,
            Instant createdAt,
            String targetType,
            String targetId) {

        this(
                recipientId,
                type,
                title,
                content,
                createdAt,
                targetType,
                targetId
        );

        this.id = id;
    }

    public String getId() {
        return id;
    }

    public Long getRecipientId() {
        return recipientId;
    }

    public String getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public String getContent() {
        return content;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getReadAt() {
        return readAt;
    }

    public String getTargetType() {
        return targetType;
    }

    public String getTargetId() {
        return targetId;
    }
}
