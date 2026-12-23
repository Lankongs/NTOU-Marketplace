
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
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

public class OrderNotificationRecoveryServiceTest {

    private MongoTemplate mongoTemplate;
    private OrderNotificationRecoveryService recoveryService;

    private static final String ORDER_ID = "order001";

    @BeforeEach
    void setUp() {

        // 使用 Mock，不操作真實 MongoDB
        mongoTemplate = mock(MongoTemplate.class);

        recoveryService =
                new OrderNotificationRecoveryService(mongoTemplate);
    }

    // 模擬 MongoDB 的 findAndModify 回傳值
    private void mockRecoverResult(OrderNotificationOutbox event) {

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(OrderNotificationOutbox.class)
        )).thenReturn(event);
    }

    // 取得原子領取使用的查詢條件
    private Document captureRecoverQuery() {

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

    // 取得原子領取使用的更新內容
    private Document captureRecoverUpdate() {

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

    // 測試 1：租約過期後可以成功重新領取
    @Test
    void shouldRecoverExpiredEvent() {

        OrderNotificationOutbox event =
                mock(OrderNotificationOutbox.class);

        when(event.getStatus()).thenReturn("processing");
        when(event.getClaimToken()).thenReturn("new-token");

        mockRecoverResult(event);

        OrderNotificationOutbox result =
                recoveryService.recoverExpired(ORDER_ID);

        assertNotNull(result);
        assertEquals("processing", result.getStatus());
        assertEquals("new-token", result.getClaimToken());

        // 已領取成功，不需要檢查是否達到次數上限
        verify(mongoTemplate, never()).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(OrderNotificationOutbox.class)
        );
    }

    // 測試 2：沒有可領取事件時回傳 null
    @Test
    void noExpiredEventShouldReturnNull() {

        mockRecoverResult(null);

        OrderNotificationOutbox result =
                recoveryService.recoverExpired(ORDER_ID);

        assertNull(result);

        // 仍會檢查是否有已達最大次數的過期事件
        verify(mongoTemplate).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(OrderNotificationOutbox.class)
        );
    }

    // 測試 3：空白訂單 ID 不可恢復
    @Test
    void blankOrderIdShouldFail() {

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> recoveryService.recoverExpired(" ")
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );

        verifyNoInteractions(mongoTemplate);
    }

    // 測試 4：必須是 processing，且租約已過期
    @Test
    void recoveryMustCheckExpiredProcessingStatus() {

        mockRecoverResult(null);

        Instant before = Instant.now();

        recoveryService.recoverExpired(ORDER_ID);

        Instant after = Instant.now();

        Document query = captureRecoverQuery();

        assertEquals(ORDER_ID, query.getString("id"));
        assertEquals("processing", query.getString("status"));

        Document leaseCondition =
                query.get("leaseUntil", Document.class);

        assertNotNull(leaseCondition);

        Instant cutoff = (Instant) leaseCondition.get("$lte");

        assertNotNull(cutoff);
        assertFalse(cutoff.isBefore(before));
        assertFalse(cutoff.isAfter(after));
    }

    // 測試 5：Recovery 必須限制最大嘗試次數
    @Test
    void recoveryMustLimitAttempts() {

        mockRecoverResult(null);

        recoveryService.recoverExpired(ORDER_ID);

        Document query = captureRecoverQuery();

        Document attempts =
                query.get("attempts", Document.class);

        assertNotNull(attempts);
        assertEquals(4, attempts.get("$lt"));
    }

    // 測試 6：恢復時必須產生新 Token，並增加 attempts
    @Test
    void recoveryMustCreateNewTokenAndIncrementAttempts() {

        mockRecoverResult(null);

        Instant before = Instant.now();

        recoveryService.recoverExpired(ORDER_ID);

        Instant after = Instant.now();

        Document update = captureRecoverUpdate();

        Document setFields =
                update.get("$set", Document.class);

        assertNotNull(setFields);

        String newToken = setFields.getString("claimToken");

        assertNotNull(newToken);
        assertDoesNotThrow(() -> UUID.fromString(newToken));

        Instant leaseUntil =
                (Instant) setFields.get("leaseUntil");

        assertNotNull(leaseUntil);

        assertFalse(
                leaseUntil.isBefore(before.plusSeconds(120))
        );

        assertFalse(
                leaseUntil.isAfter(after.plusSeconds(120))
        );

        Document inc = update.get("$inc", Document.class);

        assertNotNull(inc);

        assertEquals(
                1,
                ((Number) inc.get("attempts")).intValue()
        );
    }

    // 測試 7：達到最大次數且過期，應標記 failed
    @Test
    void exhaustedExpiredEventShouldBeMarkedFailed() {

        mockRecoverResult(null);

        recoveryService.recoverExpired(ORDER_ID);

        ArgumentCaptor<Query> queryCaptor =
                ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<Update> updateCaptor =
                ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).updateFirst(
                queryCaptor.capture(),
                updateCaptor.capture(),
                eq(OrderNotificationOutbox.class)
        );

        Document query =
                queryCaptor.getValue().getQueryObject();

        assertEquals(ORDER_ID, query.getString("id"));
        assertEquals("processing", query.getString("status"));

        Document attempts =
                query.get("attempts", Document.class);

        assertNotNull(attempts);
        assertEquals(4, attempts.get("$gte"));

        Document lease =
                query.get("leaseUntil", Document.class);

        assertNotNull(lease);
        assertNotNull(lease.get("$lte"));

        Document update =
                updateCaptor.getValue().getUpdateObject();

        Document setFields =
                update.get("$set", Document.class);

        assertEquals("failed", setFields.getString("status"));

        Document unset =
                update.get("$unset", Document.class);

        assertTrue(unset.containsKey("claimToken"));
        assertTrue(unset.containsKey("leaseUntil"));
        assertTrue(unset.containsKey("nextRetryAt"));
    }

    // 測試 8：Recovery 應回傳更新後的通知
    @Test
    void recoveryShouldReturnUpdatedEvent() {

        mockRecoverResult(null);

        recoveryService.recoverExpired(ORDER_ID);

        ArgumentCaptor<FindAndModifyOptions> captor =
                ArgumentCaptor.forClass(FindAndModifyOptions.class);

        verify(mongoTemplate).findAndModify(
                any(Query.class),
                any(Update.class),
                captor.capture(),
                eq(OrderNotificationOutbox.class)
        );

        assertTrue(captor.getValue().isReturnNew());
    }
}
