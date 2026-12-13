package com.NTOUMarketplace.backend.tracking;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** 一筆會員追蹤關係；固定的 _id 使用 MongoDB 內建唯一索引防止重複追蹤。 */
@Document(collection = "product_follows")
public record ProductFollow(@Id String id, long memberId, String productId, Instant createdAt) {
    public static String key(long memberId, String productId) {
        return memberId + ":" + productId;
    }
}
