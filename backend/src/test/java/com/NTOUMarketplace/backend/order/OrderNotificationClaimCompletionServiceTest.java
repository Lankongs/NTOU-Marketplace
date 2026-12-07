
package com.NTOUMarketplace.backend.order;

import java.time.Instant;

import org.bson.Document;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.mongodb.client.result.UpdateResult;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

public class OrderNotificationClaimCompletionServiceTest {

    private MongoTemplate mongoTemplate;
    private OrderNotificationRetryPolicy retryPolicy;
    private OrderNotificationClaimCompletionService service;

    private static final String ORDER_ID = "order001";
    private static final String TOKEN = "token-AAA";

    @BeforeEach
    void setUp() {

        mongoTemplate = mock(MongoTemplate.class);

        // RetryPolicy 是純計算類別，直接使用真實物件
        retryPolicy = new OrderNotificationRetryPolicy();

        service = new OrderNotificationClaimCompletionService(
                mongoTemplate,
                retryPolicy
        );

        // 預設模擬 MongoDB 更新成功
        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(OrderNotificationOutbox.class)
        )).thenReturn(
                UpdateResult.acknowledged(1L, 1L, null)
        );
    }

    // 模擬一筆已經被領取的通知
    private void mockClaimedEvent(int attempts) {

        OrderNotificationOutbox event =
                mock(OrderNotificationOutbox.class);

        when(event.getAttempts()).thenReturn(attempts);

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(OrderNotificationOutbox.class)
        )).thenReturn(event);
    }

    // 取得交給 MongoDB 的 Update 內容
    private Document captureUpdate() {

        ArgumentCaptor<Update> captor =
                ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).updateFirst(
                any(Query.class),
                captor.capture(),
                eq(OrderNotificationOutbox.class)
        );

        return captor.getValue().getUpdateObject();
    }

    // 測試 1：通知成功後標記 sent
    @Test
    void shouldMarkSentSuccessfully() {

        boolean result = service.markSent(
                ORDER_ID,
                TOKEN
        );

        assertTrue(result);

        Document update = captureUpdate();

        Document set = update.get("$set", Document.class);

        assertEquals("sent", set.getString("status"));
        assertNotNull(set.get("sentAt"));

        Document unset = update.get("$unset", Document.class);

        assertTrue(unset.containsKey("claimToken"));
        assertTrue(unset.containsKey("leaseUntil"));
        assertTrue(unset.containsKey("nextRetryAt"));
    }

    // 測試 2：通知成功不能重複增加 attempts
    @Test
    void markSentShouldNotIncreaseAttempts() {

        service.markSent(ORDER_ID, TOKEN);

        Document update = captureUpdate();

        Document inc = update.get("$inc", Document.class);

        assertTrue(
                inc == null || !inc.containsKey("attempts")
        );
    }

    // 測試 3：第一次失敗，30 秒後重試
    @Test
    void firstFailureShouldRetryAfter30Seconds() {

        mockClaimedEvent(1);

        Instant before = Instant.now();

        boolean result = service.markFailed(
                ORDER_ID,
                TOKEN,
                "通知服務失敗"
        );

        Instant after = Instant.now();

        assertTrue(result);

        Document update = captureUpdate();
        Document set = update.get("$set", Document.class);

        assertEquals("pending", set.getString("status"));
        assertEquals("通知服務失敗", set.getString("lastError"));

        Instant nextRetryAt =
                (Instant) set.get("nextRetryAt");

        assertNotNull(nextRetryAt);

        assertFalse(
                nextRetryAt.isBefore(before.plusSeconds(30))
        );

        assertFalse(
                nextRetryAt.isAfter(after.plusSeconds(30))
        );
    }

    // 測試 4：第二次失敗，60 秒後重試
    @Test
    void secondFailureShouldRetryAfter60Seconds() {

        mockClaimedEvent(2);

        Instant before = Instant.now();

        service.markFailed(
                ORDER_ID,
                TOKEN,
                "第二次失敗"
        );

        Instant after = Instant.now();

        Document update = captureUpdate();
        Document set = update.get("$set", Document.class);

        assertEquals("pending", set.getString("status"));

        Instant nextRetryAt =
                (Instant) set.get("nextRetryAt");

        assertFalse(
                nextRetryAt.isBefore(before.plusSeconds(60))
        );

        assertFalse(
                nextRetryAt.isAfter(after.plusSeconds(60))
        );
    }

    // 測試 5：第三次失敗，120 秒後重試
    @Test
    void thirdFailureShouldRetryAfter120Seconds() {

        mockClaimedEvent(3);

        Instant before = Instant.now();

        service.markFailed(
                ORDER_ID,
                TOKEN,
                "第三次失敗"
        );

        Instant after = Instant.now();

        Document update = captureUpdate();
        Document set = update.get("$set", Document.class);

        assertEquals("pending", set.getString("status"));

        Instant nextRetryAt =
                (Instant) set.get("nextRetryAt");

        assertFalse(
                nextRetryAt.isBefore(before.plusSeconds(120))
        );

        assertFalse(
                nextRetryAt.isAfter(after.plusSeconds(120))
        );
    }

    // 測試 6：第四次失敗後停止自動重試
    @Test
    void fourthFailureShouldStopRetry() {

        mockClaimedEvent(4);

        boolean result = service.markFailed(
                ORDER_ID,
                TOKEN,
                "第四次失敗"
        );

        assertTrue(result);

        Document update = captureUpdate();
        Document set = update.get("$set", Document.class);

        assertEquals("failed", set.getString("status"));

        Document unset = update.get("$unset", Document.class);

        assertTrue(unset.containsKey("nextRetryAt"));
        assertTrue(unset.containsKey("claimToken"));
        assertTrue(unset.containsKey("leaseUntil"));
    }

    // 測試 7：通知失敗不能再次增加 attempts
    @Test
    void markFailedShouldNotIncreaseAttempts() {

        mockClaimedEvent(2);

        service.markFailed(
                ORDER_ID,
                TOKEN,
                "測試失敗"
        );

        Document update = captureUpdate();

        Document inc = update.get("$inc", Document.class);

        assertTrue(
                inc == null || !inc.containsKey("attempts")
        );
    }

    // 測試 8：找不到目前 Token 的通知
    @Test
    void missingClaimShouldNotUpdate() {

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(OrderNotificationOutbox.class)
        )).thenReturn(null);

        boolean result = service.markFailed(
                ORDER_ID,
                TOKEN,
                "通知失敗"
        );

        assertFalse(result);

        verify(mongoTemplate, never()).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(OrderNotificationOutbox.class)
        );
    }

    // 測試 9：資料庫更新時 Token 已失效
    @Test
    void outdatedTokenShouldReturnFalse() {

        mockClaimedEvent(2);

        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(OrderNotificationOutbox.class)
        )).thenReturn(
                UpdateResult.acknowledged(0L, 0L, null)
        );

        boolean result = service.markFailed(
                ORDER_ID,
                TOKEN,
                "通知失敗"
        );

        assertFalse(result);
    }

    // 測試 10：更新時必須確認嘗試次數與 Token
    @Test
    void failedUpdateMustCheckAttemptsAndToken() {

        mockClaimedEvent(2);

        service.markFailed(
                ORDER_ID,
                TOKEN,
                "通知失敗"
        );

        ArgumentCaptor<Query> captor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).updateFirst(
                captor.capture(),
                any(Update.class),
                eq(OrderNotificationOutbox.class)
        );

        Document query = captor.getValue().getQueryObject();

        assertEquals(ORDER_ID, query.getString("id"));
        assertEquals("processing", query.getString("status"));
        assertEquals(TOKEN, query.getString("claimToken"));
        assertEquals(2, ((Number) query.get("attempts")).intValue());
    }

    // 測試 11：空白 Token 不可更新通知
    @Test
    void blankTokenShouldFail() {

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.markSent(ORDER_ID, " ")
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );


        verify(mongoTemplate, never()).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(OrderNotificationOutbox.class)
        );
    }
}
