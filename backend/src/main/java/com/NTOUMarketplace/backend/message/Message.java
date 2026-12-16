package com.NTOUMarketplace.backend.message;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// 會員間的文字訊息，商品只作為關聯，不用來區分聊天室
@Document(collection = "messages")
public class Message {
    @Id
    private String id;
    private Long senderId;
    private Long receiverId;
    private String productId;
    private String content;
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
    public Instant getSentAt() { return sentAt; }
    public Instant getReadAt() { return readAt; }
}
