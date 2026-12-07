
package com.NTOUMarketplace.backend.order;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class OrderNotificationOutboxRetryTest {

    private OrderNotificationOutbox createEvent() {

        return OrderNotificationOutbox.create(
                "order001",
                20L,
                "book001",
                "二手課本"
        );
    }

    // 測試 1：新通知可以立即進行第一次派送
    @Test
    void newEventShouldBeReadyImmediately() {

        OrderNotificationOutbox event = createEvent();

        assertEquals("pending", event.getStatus());
        assertEquals(0, event.getAttempts());
        assertNull(event.getNextRetryAt());

        assertTrue(event.isRetryDue(Instant.now()));
    }

    // 測試 2：尚未到達重試時間，不可重試
    @Test
    void retryBeforeScheduledTimeShouldBeBlocked() {

        OrderNotificationOutbox event = createEvent();

        Instant now =
                Instant.parse("2026-12-07T02:00:00Z");

        Instant retryAt = now.plusSeconds(30);

        event.scheduleRetry(
                "通知服務失敗",
                retryAt
        );

        assertEquals("pending", event.getStatus());
        assertEquals(retryAt, event.getNextRetryAt());

        assertFalse(event.isRetryDue(now));
    }

    // 測試 3：到達重試時間後可以重新處理
    @Test
    void retryShouldBeAllowedWhenDue() {

        OrderNotificationOutbox event = createEvent();

        Instant retryAt =
                Instant.parse("2026-12-07T02:00:30Z");

        event.scheduleRetry(
                "通知服務失敗",
                retryAt
        );

        assertTrue(event.isRetryDue(retryAt));

        assertTrue(
                event.isRetryDue(retryAt.plusSeconds(1))
        );
    }

    // 測試 4：達到上限後停止自動重試
    @Test
    void exhaustedEventShouldNotBeRetried() {

        OrderNotificationOutbox event = createEvent();

        event.markPermanentlyFailed(
                "通知失敗次數已達上限"
        );

        assertEquals("failed", event.getStatus());
        assertNull(event.getNextRetryAt());
        assertFalse(event.isRetryDue(Instant.now()));

        assertEquals(
                "通知失敗次數已達上限",
                event.getLastError()
        );
    }

    // 測試 5：已結束的通知不能重新安排重試
    @Test
    void completedEventCannotScheduleRetry() {

        OrderNotificationOutbox event = createEvent();

        event.markSent();

        assertThrows(
                IllegalStateException.class,
                () -> event.scheduleRetry(
                        "重新發送",
                        Instant.now().plusSeconds(30)
                )
        );
    }

    // 測試 6：安排重試時不能缺少時間
    @Test
    void retryTimeCannotBeNull() {

        OrderNotificationOutbox event = createEvent();

        assertThrows(
                IllegalArgumentException.class,
                () -> event.scheduleRetry(
                        "通知失敗",
                        null
                )
        );
    }

    // 測試 7：安排重試不應重複增加 attempts
    @Test
    void scheduleRetryShouldNotIncreaseAttempts() {

        OrderNotificationOutbox event = createEvent();

        event.scheduleRetry(
                "通知失敗",
                Instant.now().plusSeconds(30)
        );

        assertEquals(0, event.getAttempts());
    }
}
