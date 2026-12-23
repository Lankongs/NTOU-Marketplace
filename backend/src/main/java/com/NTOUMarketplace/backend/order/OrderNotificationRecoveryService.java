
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

// 負責重新領取租約已到期的通知事件
@Service
public class OrderNotificationRecoveryService {

    // 每次領取後有 120 秒的處理時間
    private static final long LEASE_SECONDS = 120;

    // 首次發送 1 次 + 最多重試 3 次 = 4 次
    private static final int MAX_ATTEMPTS =
            OrderNotificationRetryPolicy.MAX_RETRIES + 1;

    private final MongoTemplate mongoTemplate;

    public OrderNotificationRecoveryService(
            MongoTemplate mongoTemplate) {

        this.mongoTemplate = mongoTemplate;
    }

    // 恢復租約過期的通知
    // 成功領取：回傳 processing 事件
    // 沒有可領取事件：回傳 null
    public OrderNotificationOutbox recoverExpired(
            String orderId) {

        // 第一步：驗證訂單 ID
        if (orderId == null || orderId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單 ID 不正確");
        }

        Instant now = Instant.now();

        // 第二步：查詢尚未超過次數上限的過期事件
        Query recoverQuery = new Query(
                Criteria.where("id").is(orderId)
                        .and("status").is("processing")
                        .and("leaseUntil").lte(now)
                        .and("attempts").lt(MAX_ATTEMPTS)
        );

        // 第三步：產生新的領取識別碼
        String newToken = UUID.randomUUID().toString();

        Instant newLeaseUntil =
                now.plusSeconds(LEASE_SECONDS);

        // 第四步：原子更新處理權與嘗試次數
        Update recoverUpdate = new Update()
                .set("claimToken", newToken)
                .set("leaseUntil", newLeaseUntil)
                .inc("attempts", 1)
                .unset("nextRetryAt");

        FindAndModifyOptions options =
                FindAndModifyOptions.options()
                        .returnNew(true);

        // 第五步：嘗試領取
        OrderNotificationOutbox recovered =
                mongoTemplate.findAndModify(
                        recoverQuery,
                        recoverUpdate,
                        options,
                        OrderNotificationOutbox.class
                );

        if (recovered != null) {
            return recovered;
        }

        // 第六步：如果無法重新領取，
        // 檢查是否為已到達最大次數的過期事件
        Query exhaustedQuery = new Query(
                Criteria.where("id").is(orderId)
                        .and("status").is("processing")
                        .and("leaseUntil").lte(now)
                        .and("attempts").gte(MAX_ATTEMPTS)
        );

        // 第七步：達到上限時，停止自動重試
        Update exhaustedUpdate = new Update()
                .set("status", "failed")
                .set(
                        "lastError",
                        "通知處理逾時且已達最大嘗試次數"
                )
                .unset("claimToken")
                .unset("leaseUntil")
                .unset("nextRetryAt");

        // 條件與更新在同一次 MongoDB 操作中執行
        // 如果不符合條件，就不會修改任何事件
        mongoTemplate.updateFirst(
                exhaustedQuery,
                exhaustedUpdate,
                OrderNotificationOutbox.class
        );

        return null;
    }
}
