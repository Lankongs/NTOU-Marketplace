
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.bson.Document;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

public class OrderNotificationClaimServiceTest {

    private MongoTemplate mongoTemplate;
    private OrderNotificationClaimService claimService;

    private static final String ORDER_ID = "order001";

    @BeforeEach
    void setUp() {

        // 使用假的 MongoTemplate，不會連接資料庫
        mongoTemplate = mock(MongoTemplate.class);

        claimService =
                new OrderNotificationClaimService(mongoTemplate);
    }

    // 建立 MongoTemplate 的假回傳結果
    private void mockClaimResult(OrderNotificationOutbox event) {

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(OrderNotificationOutbox.class)
        )).thenReturn(event);
    }

    // 取得被傳入 MongoDB 的 Query
    private Document captureQuery() {

        ArgumentCaptor<Query> captor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).findAndModify(
                captor.capture(),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(OrderNotificationOutbox.class)
        );

        return captor.getValue().getQueryObject();
    }

    // 取得被傳入 MongoDB 的 Update
    private Document captureUpdate() {

        ArgumentCaptor<Update> captor =
                ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).findAndModify(
                any(Query.class),
                captor.capture(),
                any(FindAndModifyOptions.class),
                eq(OrderNotificationOutbox.class)
        );

        return captor.getValue().getUpdateObject();
    }

    // 測試 1：正常領取 pending 事件
    @Test
    void shouldClaimPendingEvent() {

        OrderNotificationOutbox event =
                mock(OrderNotificationOutbox.class);

        when(event.getStatus()).thenReturn("processing");

        mockClaimResult(event);

        OrderNotificationOutbox result =
                claimService.claim(ORDER_ID);

        assertNotNull(result);
        assertEquals("processing", result.getStatus());

        verify(mongoTemplate, times(1))
                .findAndModify(
                        any(Query.class),
                        any(Update.class),
                        any(FindAndModifyOptions.class),
                        eq(OrderNotificationOutbox.class)
                );
    }

    // 測試 2：沒有符合條件的事件
    @Test
    void unavailableEventShouldReturnNull() {

        mockClaimResult(null);

        OrderNotificationOutbox result =
                claimService.claim(ORDER_ID);

        assertNull(result);
    }

    // 測試 3：訂單 ID 不合法
    @Test
    void blankOrderIdShouldFail() {

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> claimService.claim(" ")
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );

        verifyNoInteractions(mongoTemplate);
    }

    // 測試 4：只能領取 pending 狀態
    @Test
    void claimMustRequirePendingStatus() {

        mockClaimResult(null);

        claimService.claim(ORDER_ID);

        Document query = captureQuery();

        assertEquals(
                ORDER_ID,
                query.getString("id")
        );

        assertEquals(
                "pending",
                query.getString("status")
        );
    }

    // 測試 5：必須設定 processing、Token 和租約
    @Test
    void claimMustSetProcessingAndLease() {

        mockClaimResult(null);

        Instant before = Instant.now();

        claimService.claim(ORDER_ID);

        Instant after = Instant.now();

        Document update = captureUpdate();

        Document setFields =
                update.get("$set", Document.class);

        assertNotNull(setFields);

        assertEquals(
                "processing",
                setFields.getString("status")
        );

        String token = setFields.getString("claimToken");

        assertNotNull(token);

        // 確認 Token 格式有效
        assertDoesNotThrow(() -> UUID.fromString(token));

        Instant leaseUntil =
                (Instant) setFields.get("leaseUntil");

        assertNotNull(leaseUntil);

        assertFalse(
                leaseUntil.isBefore(before.plusSeconds(120))
        );

        assertFalse(
                leaseUntil.isAfter(after.plusSeconds(120))
        );
    }

    // 測試 6：必須限制最大嘗試次數
    @Test
    void claimMustLimitAttempts() {

        mockClaimResult(null);

        claimService.claim(ORDER_ID);

        Document query = captureQuery();

        Document attempts =
                query.get("attempts", Document.class);

        assertNotNull(attempts);

        assertEquals(
                4,
                attempts.get("$lt")
        );
    }

    // 測試 7：必須檢查 nextRetryAt
    @Test
    void claimMustCheckRetryTime() {

        mockClaimResult(null);

        Instant before = Instant.now();

        claimService.claim(ORDER_ID);

        Instant after = Instant.now();

        Document query = captureQuery();

        @SuppressWarnings("unchecked")
        List<Document> conditions =
                (List<Document>) query.get("$or");

        assertNotNull(conditions);
        assertEquals(2, conditions.size());

        // 第一個條件：nextRetryAt 是 null
        assertTrue(
                conditions.stream().anyMatch(condition ->
                        condition.containsKey("nextRetryAt")
                        && condition.get("nextRetryAt") == null
                )
        );

        // 第二個條件：nextRetryAt <= 現在時間
        boolean hasDueTimeCondition = false;

        for (Document condition : conditions) {

            if (!(condition.get("nextRetryAt")
                    instanceof Document retryCondition)) {
                continue;
            }

            Instant cutoff =
                    (Instant) retryCondition.get("$lte");

            if (cutoff != null
                    && !cutoff.isBefore(before)
                    && !cutoff.isAfter(after)) {

                hasDueTimeCondition = true;
            }
        }

        assertTrue(hasDueTimeCondition);
    }

    // 測試 8：領取時必須原子增加 attempts
    @Test
    void claimMustIncrementAttempts() {

        mockClaimResult(null);

        claimService.claim(ORDER_ID);

        Document update = captureUpdate();

        Document increment =
                update.get("$inc", Document.class);

        assertNotNull(increment);

        assertEquals(
                1,
                ((Number) increment.get("attempts")).intValue()
        );

        // 領取後要清除原本的重試時間
        Document unset =
                update.get("$unset", Document.class);

        assertNotNull(unset);
        assertTrue(unset.containsKey("nextRetryAt"));
    }
}
