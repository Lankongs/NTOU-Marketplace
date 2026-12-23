
package com.NTOUMarketplace.backend.order;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class OrderNotificationRetryPolicyTest {

    private OrderNotificationRetryPolicy retryPolicy;

    @BeforeEach
    void setUp() {

        // 此類別只負責計算，不需要使用 Mockito
        retryPolicy = new OrderNotificationRetryPolicy();
    }

    // 測試 1：第一次失敗，等待 30 秒
    @Test
    void firstFailureShouldWait30Seconds() {

        Duration delay = retryPolicy.getRetryDelay(1);

        assertEquals(
                Duration.ofSeconds(30),
                delay
        );
    }

    // 測試 2：第二次失敗，等待 60 秒
    @Test
    void secondFailureShouldWait60Seconds() {

        Duration delay = retryPolicy.getRetryDelay(2);

        assertEquals(
                Duration.ofSeconds(60),
                delay
        );
    }

    // 測試 3：第三次失敗，等待 120 秒
    @Test
    void thirdFailureShouldWait120Seconds() {

        Duration delay = retryPolicy.getRetryDelay(3);

        assertEquals(
                Duration.ofSeconds(120),
                delay
        );
    }

    // 測試 4：前三次失敗仍允許重試
    @Test
    void firstThreeFailuresShouldAllowRetry() {

        assertTrue(retryPolicy.canRetry(1));
        assertTrue(retryPolicy.canRetry(2));
        assertTrue(retryPolicy.canRetry(3));
    }

    // 測試 5：第四次失敗後停止重試
    @Test
    void fourthFailureShouldStopRetry() {

        assertFalse(retryPolicy.canRetry(4));

        assertTrue(
                retryPolicy.shouldStopRetry(4)
        );
    }

    // 測試 6：正確計算下一次重試時間
    @Test
    void shouldCalculateNextRetryTime() {

        Instant failedAt =
                Instant.parse("2026-12-07T02:00:00Z");

        Instant nextRetryAt =
                retryPolicy.calculateNextRetryAt(
                        2,
                        failedAt
                );

        assertEquals(
                Instant.parse("2026-12-07T02:01:00Z"),
                nextRetryAt
        );
    }

    // 測試 7：失敗次數不合法時應拒絕
    @Test
    void invalidAttemptCountShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> retryPolicy.getRetryDelay(0)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> retryPolicy.getRetryDelay(4)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> retryPolicy.canRetry(-1)
        );
    }

    // 測試 8：沒有失敗時間時應拒絕
    @Test
    void missingFailedTimeShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> retryPolicy.calculateNextRetryAt(
                        1,
                        null
                )
        );
    }
}
