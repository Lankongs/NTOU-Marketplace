package com.NTOUMarketplace.backend.message;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// 同一組會員共用對話，舊訊息沒有 imageId 時沿用純文字顯示。
@Document(collection = "messages")
public class Message {
    @Id
    private String id;
    private Long senderId;
    private Long receiverId;
    private String productId;
    private String content;
    private String imageId;
    private Instant sentAt;
    private Instant readAt;

    public Message() {}

    public Message(String id, Long senderId, Long receiverId, String productId,
            String content, Instant sentAt) {
        this.id = id;
        this.senderId = senderId;
        this.receiverId = receiverId;
        this.productId = productId;
        this.content = content;
        this.sentAt = sentAt;
    }

    public String getId() { return id; }
    public Long getSenderId() { return senderId; }
    public Long getReceiverId() { return receiverId; }
    public String getProductId() { return productId; }
    public String getContent() { return content; }
    public String getImageId() { return imageId; }
    void setImageId(String imageId) { this.imageId = imageId; }
    public Instant getSentAt() { return sentAt; }
    public Instant getReadAt() { return readAt; }
}
