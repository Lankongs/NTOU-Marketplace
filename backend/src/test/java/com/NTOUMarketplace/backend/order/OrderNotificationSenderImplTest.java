
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.notification.NotificationService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class OrderNotificationSenderImplTest {

    private NotificationService notificationService;
    private OrderNotificationSenderImpl sender;

    @BeforeEach
    void setUp() {

        notificationService = mock(NotificationService.class);

        sender = new OrderNotificationSenderImpl(
                notificationService
        );
    }

    // 建立模擬已經領取的通知事件
    private OrderNotificationOutbox claimedEvent() {

        OrderNotificationOutbox event =
                mock(OrderNotificationOutbox.class);

        when(event.getStatus()).thenReturn("processing");
        when(event.getClaimToken()).thenReturn("token-AAA");

        when(event.getOrderId()).thenReturn("order001");
        when(event.getSellerId()).thenReturn(20L);
        when(event.getProductId()).thenReturn("book001");
        when(event.getProductName()).thenReturn("二手課本");

        return event;
    }

    // 測試 1：已領取的事件可以呼叫通知服務
    @Test
    void shouldSendClaimedNotification() {

        OrderNotificationOutbox event = claimedEvent();

        sender.send(event);

        verify(notificationService, times(1))
                .notifyOrderPlacedOnce(
                        20L,
                        "order001",
                        "book001",
                        "二手課本"
                );
    }

    // 測試 2：null 事件不可派送
    @Test
    void nullEventShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> sender.send(null)
        );

        verifyNoInteractions(notificationService);
    }

    // 測試 3：pending 事件尚未領取，不可派送
    @Test
    void pendingEventShouldFail() {

        OrderNotificationOutbox event =
                OrderNotificationOutbox.create(
                        "order001",
                        20L,
                        "book001",
                        "二手課本"
                );

        assertThrows(
                IllegalStateException.class,
                () -> sender.send(event)
        );

        verifyNoInteractions(notificationService);
    }

    // 測試 4：缺少 Token 不可派送
    @Test
    void missingClaimTokenShouldFail() {

        OrderNotificationOutbox event =
                mock(OrderNotificationOutbox.class);

        when(event.getStatus()).thenReturn("processing");
        when(event.getClaimToken()).thenReturn(null);

        assertThrows(
                IllegalStateException.class,
                () -> sender.send(event)
        );

        verifyNoInteractions(notificationService);
    }

    // 測試 5：sent 事件不可再次派送
    @Test
    void sentEventShouldFail() {

        OrderNotificationOutbox event =
                OrderNotificationOutbox.create(
                        "order001",
                        20L,
                        "book001",
                        "二手課本"
                );

        event.markSent();

        assertThrows(
                IllegalStateException.class,
                () -> sender.send(event)
        );

        verifyNoInteractions(notificationService);
    }
}
