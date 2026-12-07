
package com.NTOUMarketplace.backend.notification;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

public class NotificationServiceOrderTest {

    private NotificationRepository repository;
    private NotificationService service;

    private static final Long SELLER_ID = 20L;
    private static final String ORDER_ID = "order001";
    private static final String PRODUCT_ID = "book001";
    private static final String PRODUCT_NAME = "二手課本";

    private static final String NOTIFICATION_ID =
            "order-placed:order001";

    // 每次測試前建立假的通知 Repository
    // 不連接真正的 MongoDB
    @BeforeEach
    void setUp() {

        repository = mock(NotificationRepository.class);

        service = new NotificationService(repository);
    }

    // 建立一筆已存在的訂單通知
    private Notification createExistingNotification() {

        return new Notification(
                NOTIFICATION_ID,
                SELLER_ID,
                NotificationType.ORDER_PLACED.name(),
                "收到新訂單",
                "你的商品「二手課本」已有人下單",
                Instant.now(),
                "PRODUCT",
                PRODUCT_ID
        );
    }

    // 測試 1：第一次通知應成功建立
    @Test
    void firstNotificationShouldBeCreated() {

        // 模擬資料庫中尚未有此通知
        when(repository.findById(NOTIFICATION_ID))
                .thenReturn(Optional.empty());

        // 模擬 insert 成功
        when(repository.insert(any(Notification.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        Notification result = service.notifyOrderPlacedOnce(
                SELLER_ID,
                ORDER_ID,
                PRODUCT_ID,
                PRODUCT_NAME
        );

        assertNotNull(result);

        assertEquals(NOTIFICATION_ID, result.getId());
        assertEquals(SELLER_ID, result.getRecipientId());

        assertEquals(
                NotificationType.ORDER_PLACED.name(),
                result.getType()
        );

        assertEquals("PRODUCT", result.getTargetType());
        assertEquals(PRODUCT_ID, result.getTargetId());

        // 確認只新增一次通知
        verify(repository, times(1))
                .insert(any(Notification.class));
    }

    // 測試 2：已經存在通知時，不可再次新增
    @Test
    void existingNotificationShouldNotBeDuplicated() {

        Notification existing = createExistingNotification();

        when(repository.findById(NOTIFICATION_ID))
                .thenReturn(Optional.of(existing));

        Notification result = service.notifyOrderPlacedOnce(
                SELLER_ID,
                ORDER_ID,
                PRODUCT_ID,
                PRODUCT_NAME
        );

        // 應直接回傳原本的通知
        assertSame(existing, result);

        // 不應呼叫 insert
        verify(repository, never())
                .insert(any(Notification.class));
    }

    // 測試 3：兩個請求同時新增相同通知時，應回傳既有通知
    @Test
    void duplicateKeyShouldReturnExistingNotification() {

        Notification existing = createExistingNotification();

        // 第一次查詢：尚未存在
        // 插入衝突後第二次查詢：通知已經存在
        when(repository.findById(NOTIFICATION_ID))
                .thenReturn(
                        Optional.empty(),
                        Optional.of(existing)
                );

        // 模擬另一個請求已經先新增通知
        when(repository.insert(any(Notification.class)))
                .thenThrow(new DuplicateKeyException(
                        "Duplicate notification ID"
                ));

        Notification result = service.notifyOrderPlacedOnce(
                SELLER_ID,
                ORDER_ID,
                PRODUCT_ID,
                PRODUCT_NAME
        );

        assertSame(existing, result);

        // 插入只嘗試一次
        verify(repository, times(1))
                .insert(any(Notification.class));

        // 查詢總共發生兩次
        verify(repository, times(2))
                .findById(NOTIFICATION_ID);
    }

    // 測試 4：同一個通知 ID 不可對應到錯誤賣家
    @Test
    void wrongSellerShouldFail() {

        Notification wrongNotification = new Notification(
                NOTIFICATION_ID,
                999L,
                NotificationType.ORDER_PLACED.name(),
                "收到新訂單",
                "測試內容",
                Instant.now(),
                "PRODUCT",
                PRODUCT_ID
        );

        when(repository.findById(NOTIFICATION_ID))
                .thenReturn(Optional.of(wrongNotification));

        assertThrows(
                IllegalStateException.class,
                () -> service.notifyOrderPlacedOnce(
                        SELLER_ID,
                        ORDER_ID,
                        PRODUCT_ID,
                        PRODUCT_NAME
                )
        );

        verify(repository, never())
                .insert(any(Notification.class));
    }

    // 測試 5：訂單 ID 不可為空
    @Test
    void blankOrderIdShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.notifyOrderPlacedOnce(
                        SELLER_ID,
                        "",
                        PRODUCT_ID,
                        PRODUCT_NAME
                )
        );

        verifyNoInteractions(repository);
    }

    // 測試 6：商品名稱不可為空
    @Test
    void blankProductNameShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.notifyOrderPlacedOnce(
                        SELLER_ID,
                        ORDER_ID,
                        PRODUCT_ID,
                        " "
                )
        );

        verifyNoInteractions(repository);
    }

    // 測試 7：重複鍵衝突後仍找不到通知，應回報錯誤
    @Test
    void duplicateKeyWithoutExistingNotificationShouldFail() {

        when(repository.findById(NOTIFICATION_ID))
                .thenReturn(Optional.empty());

        when(repository.insert(any(Notification.class)))
                .thenThrow(new DuplicateKeyException(
                        "Duplicate notification ID"
                ));

        assertThrows(
                IllegalStateException.class,
                () -> service.notifyOrderPlacedOnce(
                        SELLER_ID,
                        ORDER_ID,
                        PRODUCT_ID,
                        PRODUCT_NAME
                )
        );

        verify(repository, times(2))
                .findById(NOTIFICATION_ID);
    }
}
