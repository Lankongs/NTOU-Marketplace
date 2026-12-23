
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

// 負責原子領取等待派送的訂單通知
@Service
public class OrderNotificationClaimService {

    // 每次領取的有效時間：120 秒
    private static final long LEASE_SECONDS = 120;

    private final MongoTemplate mongoTemplate;

    public OrderNotificationClaimService(
            MongoTemplate mongoTemplate) {

        this.mongoTemplate = mongoTemplate;
    }

    // 嘗試領取一筆 pending 訂單通知
    // 成功：回傳已更新成 processing 的事件
    // 失敗：回傳 null
    public OrderNotificationOutbox claim(String orderId) {

        // 第一步：驗證訂單 ID
        if (orderId == null || orderId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單 ID 不正確");
        }

        // 第二步：產生本次領取的 Token 和租約時間
        Instant now = Instant.now();

        String token = UUID.randomUUID().toString();

        Instant leaseUntil =
                now.plusSeconds(LEASE_SECONDS);

        // 第三步：建立基本查詢條件
        Query query = new Query();

        // 必須是指定訂單
        query.addCriteria(
                Criteria.where("id").is(orderId)
        );

        // 必須是 pending 狀態
        query.addCriteria(
                Criteria.where("status").is("pending")
        );

        // 最多嘗試 4 次
        // attempts = 0、1、2、3 時可以領取
        // attempts = 4 時不可以再領取
        query.addCriteria(
                Criteria.where("attempts").lt(
                        OrderNotificationRetryPolicy.MAX_RETRIES + 1
                )
        );

        // 第四步：確認重試時間
        // 新通知的 nextRetryAt 為 null，可以立即領取
        // 有重試時間的通知，必須等到指定時間
        query.addCriteria(
                new Criteria().orOperator(
                        Criteria.where("nextRetryAt").is(null),
                        Criteria.where("nextRetryAt").lte(now)
                )
        );

        // 第五步：原子更新
        Update update = new Update()
                .set("status", "processing")
                .set("claimToken", token)
                .set("leaseUntil", leaseUntil)
                .inc("attempts", 1)
                .unset("nextRetryAt");

        // 領取成功後回傳更新過的事件
        FindAndModifyOptions options =
                FindAndModifyOptions.options()
                        .returnNew(true);

        // 第六步：MongoDB 原子領取
        return mongoTemplate.findAndModify(
                query,
                update,
                options,
                OrderNotificationOutbox.class
        );
    }
}
