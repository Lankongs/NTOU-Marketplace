package com.NTOUMarketplace.backend.message;

import jakarta.annotation.PostConstruct;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

// 只補建 messages 的具名索引，不刪除資料、既有索引或其他 Collection
@Component
public class MessageIndexInitializer {
    private final MongoTemplate mongo;

    public MessageIndexInitializer(MongoTemplate mongo) { this.mongo = mongo; }

    @PostConstruct
    void initialize() {
        // 沿用會員與商品模組的啟動檢查；權限不足或索引衝突時停止啟動，不偷偷刪除重建
        var indexes = mongo.indexOps(Message.class);
        indexes.createIndex(new Index().on("senderId", Sort.Direction.ASC).on("receiverId", Sort.Direction.ASC)
            .on("sentAt", Sort.Direction.DESC).on("_id", Sort.Direction.DESC).named("messages_sender_history"));
        indexes.createIndex(new Index().on("receiverId", Sort.Direction.ASC).on("senderId", Sort.Direction.ASC)
            .on("sentAt", Sort.Direction.DESC).on("_id", Sort.Direction.DESC).named("messages_receiver_history"));
        indexes.createIndex(new Index().on("receiverId", Sort.Direction.ASC).on("readAt", Sort.Direction.ASC)
            .on("senderId", Sort.Direction.ASC).on("sentAt", Sort.Direction.ASC).on("_id", Sort.Direction.ASC)
            .named("messages_unread"));
    }
}
