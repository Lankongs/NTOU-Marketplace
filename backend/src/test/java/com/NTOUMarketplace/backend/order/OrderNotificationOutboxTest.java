
package com.NTOUMarketplace.backend.order;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class OrderNotificationOutboxTest {

    // 建立測試用通知事件
    private OrderNotificationOutbox createEvent() {

        return OrderNotificationOutbox.create(
                "order001",
                20L,
                "book001",
                "二手課本"
        );
    }

    // 測試 1：正常建立待通知事件
    @Test
    void shouldCreatePendingEvent() {

        OrderNotificationOutbox event = createEvent();

        assertEquals("order001", event.getId());
        assertEquals("order001", event.getOrderId());
        assertEquals(20L, event.getSellerId());
        assertEquals("book001", event.getProductId());
        assertEquals("二手課本", event.getProductName());

        assertEquals("pending", event.getStatus());
        assertEquals(0, event.getAttempts());

        assertNull(event.getSentAt());
        assertNotNull(event.getCreatedAt());
    }

    // 測試 2：通知成功後狀態應改為 sent
    @Test
    void shouldMarkEventSent() {

        OrderNotificationOutbox event = createEvent();

        event.markSent();

        assertEquals("sent", event.getStatus());
        assertEquals(1, event.getAttempts());
        assertNotNull(event.getSentAt());
        assertNull(event.getLastError());
    }

    // 測試 3：通知失敗後應保留 pending
    @Test
    void shouldKeepPendingAfterFailure() {

        OrderNotificationOutbox event = createEvent();

        event.markFailed("通知服務暫時無法使用");

        assertEquals("pending", event.getStatus());
        assertEquals(1, event.getAttempts());

        assertEquals(
                "通知服務暫時無法使用",
                event.getLastError()
        );

        assertNull(event.getSentAt());
    }

    // 測試 4：通知失敗後仍可以再次嘗試
    @Test
    void shouldAllowRetryAfterFailure() {

        OrderNotificationOutbox event = createEvent();

        // 第一次通知失敗
        event.markFailed("第一次通知失敗");

        // 第二次通知成功
        event.markSent();

        assertEquals("sent", event.getStatus());
        assertEquals(2, event.getAttempts());

        assertNull(event.getLastError());
        assertNotNull(event.getSentAt());
    }

    // 測試 5：同一事件不能重複標記成功
    @Test
    void alreadySentEventShouldNotBeMarkedAgain() {

        OrderNotificationOutbox event = createEvent();

        event.markSent();

        assertThrows(
                IllegalStateException.class,
                event::markSent
        );

        assertEquals(1, event.getAttempts());
    }

    // 測試 6：沒有訂單 ID 不可建立通知
    @Test
    void missingOrderIdShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> OrderNotificationOutbox.create(
                        "",
                        20L,
                        "book001",
                        "二手課本"
                )
        );
    }
}
