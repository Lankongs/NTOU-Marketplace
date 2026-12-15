package com.NTOUMarketplace.backend.review;

import java.time.Instant;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

// 每張訂單每一方一份文件，商品與交易對象的評價一次寫入。
@Document("reviews")
public record Review(@Id String id, @Version Long version, String orderId,
                     Long author, Long recipient, String role, String alias,
                     Instant createdAt, Instant updatedAt, List<Entry> entries) {
    public record Entry(String productId, String name, int rating, String comment, List<String> tags) {}
    public record Input(String productId, Integer rating, String comment, List<String> tags) {}
    public record Form(Long version, List<Input> entries) {}
}
