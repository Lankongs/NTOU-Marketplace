
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.notification.NotificationService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class OrderNotificationSenderTest {

    private NotificationService notificationService;
    private OrderNotificationSenderImpl sender;

    private OrderNotificationOutbox event;

    private static final String ORDER_ID = "order123";
    private static final String PRODUCT_ID = "product456";
    private static final String PRODUCT_NAME = "測試商品";

    private static final Long SELLER_ID = 200L;

    @BeforeEach
    void setUp() {

        // 使用假的通知服務，不寫入資料庫
        notificationService = mock(NotificationService.class);

        // 測試真正的 Sender
        sender = new OrderNotificationSenderImpl(
                notificationService
        );

        // 模擬一筆已被 ClaimService 領取的事件
        event = mock(OrderNotificationOutbox.class);

        when(event.getStatus())
                .thenReturn("processing");

        when(event.getClaimToken())
                .thenReturn("claim-token-123");

        when(event.getSellerId())
                .thenReturn(SELLER_ID);

        when(event.getOrderId())
                .thenReturn(ORDER_ID);

        when(event.getProductId())
                .thenReturn(PRODUCT_ID);

        when(event.getProductName())
                .thenReturn(PRODUCT_NAME);
    }

    // ==========================================
    // 測試 1：正確派送訂單通知
    // ==========================================

    @Test
    void shouldSendOrderNotificationWithCorrectIds() {

        sender.send(event);

        // 驗證訂單 ID、商品 ID 沒有傳反
        verify(notificationService, times(1))
                .notifyOrderPlacedOnce(
                        SELLER_ID,
                        ORDER_ID,
                        PRODUCT_ID,
                        PRODUCT_NAME
                );
    }

    // ==========================================
    // 測試 2：未領取的通知不可直接派送
    // ==========================================

    @Test
    void shouldRejectPendingEvent() {

        when(event.getStatus())
                .thenReturn("pending");

        assertThrows(
                IllegalStateException.class,
                () -> sender.send(event)
        );

        verifyNoInteractions(notificationService);
    }

    // ==========================================
    // 測試 3：缺少領取 Token 不可派送
    // ==========================================

    @Test
    void shouldRejectMissingClaimToken() {

        when(event.getClaimToken())
                .thenReturn("   ");

        assertThrows(
                IllegalStateException.class,
                () -> sender.send(event)
        );

        verifyNoInteractions(notificationService);
    }

    // ==========================================
    // 測試 4：通知事件不可為 null
    // ==========================================

    @Test
    void shouldRejectNullEvent() {

        assertThrows(
                IllegalArgumentException.class,
                () -> sender.send(null)
        );

        verifyNoInteractions(notificationService);
    }
}
