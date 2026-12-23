
package com.NTOUMarketplace.backend.order;

import java.time.Instant;

import com.mongodb.client.result.UpdateResult;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

// 負責安全更新通知成功或失敗後的狀態
@Service
public class OrderNotificationClaimCompletionService {

    private final MongoTemplate mongoTemplate;

    // 新增：通知重試策略
    private final OrderNotificationRetryPolicy retryPolicy;

    // Spring Boot 自動提供 MongoTemplate 與 RetryPolicy
    public OrderNotificationClaimCompletionService(
            MongoTemplate mongoTemplate,
            OrderNotificationRetryPolicy retryPolicy) {

        this.mongoTemplate = mongoTemplate;
        this.retryPolicy = retryPolicy;
    }

    // 建立包含訂單 ID、processing 和 Token 的查詢條件
    private Query createClaimQuery(
            String orderId,
            String claimToken) {

        if (orderId == null || orderId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單 ID 不正確");
        }

        if (claimToken == null || claimToken.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "通知領取識別碼不正確");
        }

        return new Query(
                Criteria.where("id").is(orderId)
                        .and("status").is("processing")
                        .and("claimToken").is(claimToken)
        );
    }

    // 通知成功：processing -> sent
    public boolean markSent(
            String orderId,
            String claimToken) {

        Query query = createClaimQuery(orderId, claimToken);

        Update update = new Update()
                .set("status", "sent")
                .set("sentAt", Instant.now())
                .set("lastError", null)
                .unset("claimToken")
                .unset("leaseUntil")
                .unset("nextRetryAt");

        UpdateResult result = mongoTemplate.updateFirst(
                query,
                update,
                OrderNotificationOutbox.class
        );

        // attempts 已經在 ClaimService 增加
        // 這裡不能再次增加
        return result.getModifiedCount() == 1;
    }

    // 通知失敗：依照 attempts 安排重試或停止
    public boolean markFailed(
            String orderId,
            String claimToken,
            String error) {

        // 第一步：驗證參數並建立條件
        Query query = createClaimQuery(orderId, claimToken);

        // 第二步：讀取目前持有該 Token 的通知
        OrderNotificationOutbox event = mongoTemplate.findOne(
                query,
                OrderNotificationOutbox.class
        );

        // 找不到代表可能已經失去處理權
        if (event == null) {
            return false;
        }

        // 第三步：取得 ClaimService 已記錄的嘗試次數
        int attempts = event.getAttempts();

        if (attempts < 1) {
            throw new IllegalStateException(
                    "通知嘗試次數不正確");
        }

        // 統一處理錯誤訊息
        String message = error == null || error.isBlank()
                ? "未知通知錯誤"
                : error;

        if (message.length() > 200) {
            message = message.substring(0, 200);
        }

        // 第四步：使用目前嘗試次數作為更新條件
        // 避免讀取後資料發生改變，卻覆寫新資料
        query.addCriteria(
                Criteria.where("attempts").is(attempts)
        );

        Update update = new Update()
                .set("lastError", message)
                .unset("claimToken")
                .unset("leaseUntil");

        // 第五步：判斷還能不能重試
        if (retryPolicy.canRetry(attempts)) {

            // 例如第一次失敗，30 秒後才可以再次領取
            Instant nextRetryAt =
                    retryPolicy.calculateNextRetryAt(
                            attempts,
                            Instant.now()
                    );

            update.set("status", "pending")
                    .set("nextRetryAt", nextRetryAt);

        } else {

            // 第四次嘗試仍失敗，停止自動重試
            update.set("status", "failed")
                    .unset("nextRetryAt");
        }

        // 第六步：原子更新
        // MongoDB 會重新檢查 Token、狀態與 attempts
        UpdateResult result = mongoTemplate.updateFirst(
                query,
                update,
                OrderNotificationOutbox.class
        );

        return result.getModifiedCount() == 1;
    }
}
