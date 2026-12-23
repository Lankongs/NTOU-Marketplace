
package com.NTOUMarketplace.backend.order;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

public class OrderNotificationDispatcherTest {

    private OrderNotificationClaimService claimService;
    private OrderNotificationRecoveryService recoveryService;
    private OrderNotificationSender sender;
    private OrderNotificationClaimCompletionService completionService;

    private OrderNotificationDispatcher dispatcher;

    private static final String ORDER_ID = "order001";
    private static final String TOKEN = "token-AAA";

    @BeforeEach
    void setUp() {

        // 所有外部元件都使用假的 Mock
        claimService = mock(OrderNotificationClaimService.class);
        recoveryService = mock(OrderNotificationRecoveryService.class);
        sender = mock(OrderNotificationSender.class);

        completionService =
                mock(OrderNotificationClaimCompletionService.class);

        dispatcher = new OrderNotificationDispatcher(
                claimService,
                recoveryService,
                sender,
                completionService
        );
    }

    // 模擬已取得處理權的通知
    private OrderNotificationOutbox claimedEvent(String token) {

        OrderNotificationOutbox event =
                mock(OrderNotificationOutbox.class);

        when(event.getId()).thenReturn(ORDER_ID);
        when(event.getOrderId()).thenReturn(ORDER_ID);
        when(event.getStatus()).thenReturn("processing");
        when(event.getClaimToken()).thenReturn(token);

        return event;
    }

    // 測試 1：正常 pending 通知可以成功派送
    @Test
    void shouldDispatchPendingEventSuccessfully() {

        OrderNotificationOutbox event =
                claimedEvent(TOKEN);

        when(claimService.claim(ORDER_ID))
                .thenReturn(event);

        when(completionService.markSent(ORDER_ID, TOKEN))
                .thenReturn(true);

        boolean result = dispatcher.dispatchOne(ORDER_ID);

        assertTrue(result);

        // 領取成功時，不需要執行 Recovery
        verifyNoInteractions(recoveryService);

        // 確認執行順序
        var executionOrder = inOrder(
                claimService,
                sender,
                completionService
        );

        executionOrder.verify(claimService)
                .claim(ORDER_ID);

        executionOrder.verify(sender)
                .send(event);

        executionOrder.verify(completionService)
                .markSent(ORDER_ID, TOKEN);
    }

    // 測試 2：pending 領取失敗，應嘗試恢復
    @Test
    void shouldRecoverExpiredEventAndDispatch() {

        String newToken = "token-BBB";

        OrderNotificationOutbox event =
                claimedEvent(newToken);

        // 一般領取失敗
        when(claimService.claim(ORDER_ID))
                .thenReturn(null);

        // 逾時恢復成功
        when(recoveryService.recoverExpired(ORDER_ID))
                .thenReturn(event);

        when(completionService.markSent(ORDER_ID, newToken))
                .thenReturn(true);

        boolean result = dispatcher.dispatchOne(ORDER_ID);

        assertTrue(result);

        // 確認必須先 Claim，再 Recovery，最後派送
        var executionOrder = inOrder(
                claimService,
                recoveryService,
                sender,
                completionService
        );

        executionOrder.verify(claimService)
                .claim(ORDER_ID);

        executionOrder.verify(recoveryService)
                .recoverExpired(ORDER_ID);

        executionOrder.verify(sender)
                .send(event);

        executionOrder.verify(completionService)
                .markSent(ORDER_ID, newToken);
    }

    // 測試 3：Claim 和 Recovery 都失敗，不可派送
    @Test
    void noAvailableEventShouldReturnFalse() {

        when(claimService.claim(ORDER_ID))
                .thenReturn(null);

        when(recoveryService.recoverExpired(ORDER_ID))
                .thenReturn(null);

        boolean result = dispatcher.dispatchOne(ORDER_ID);

        assertFalse(result);

        verify(claimService).claim(ORDER_ID);
        verify(recoveryService).recoverExpired(ORDER_ID);

        verifyNoInteractions(sender, completionService);
    }

    // 測試 4：通知失敗時應保存失敗狀態
    @Test
    void sendFailureShouldMarkFailed() {

        OrderNotificationOutbox event =
                claimedEvent(TOKEN);

        when(claimService.claim(ORDER_ID))
                .thenReturn(event);

        doThrow(new IllegalStateException("通知服務失敗"))
                .when(sender).send(event);

        when(completionService.markFailed(
                ORDER_ID,
                TOKEN,
                "通知服務失敗"
        )).thenReturn(true);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> dispatcher.dispatchOne(ORDER_ID)
        );

        assertEquals("通知服務失敗", ex.getMessage());

        verify(completionService).markFailed(
                ORDER_ID,
                TOKEN,
                "通知服務失敗"
        );

        verify(completionService, never())
                .markSent(anyString(), anyString());
    }

    // 測試 5：空白訂單 ID 不可處理
    @Test
    void blankOrderIdShouldFail() {

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> dispatcher.dispatchOne(" ")
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );

        verifyNoInteractions(
                claimService,
                recoveryService,
                sender,
                completionService
        );
    }

    // 測試 6：領取成功卻沒有 Token，不能派送
    @Test
    void missingTokenShouldFail() {

        OrderNotificationOutbox event =
                claimedEvent("");

        when(claimService.claim(ORDER_ID))
                .thenReturn(event);

        assertThrows(
                IllegalStateException.class,
                () -> dispatcher.dispatchOne(ORDER_ID)
        );

        verifyNoInteractions(sender, completionService);
    }

    // 測試 7：成功派送但無法標記 sent，應回報錯誤
    @Test
    void completionFailureShouldNotReturnSuccess() {

        OrderNotificationOutbox event =
                claimedEvent(TOKEN);

        when(claimService.claim(ORDER_ID))
                .thenReturn(event);

        when(completionService.markSent(ORDER_ID, TOKEN))
                .thenReturn(false);

        assertThrows(
                IllegalStateException.class,
                () -> dispatcher.dispatchOne(ORDER_ID)
        );

        verify(sender).send(event);

        // 通知可能已送出，不應直接覆寫成 pending
        verify(completionService, never())
                .markFailed(anyString(), anyString(), anyString());
    }

    // 測試 8：更新失敗狀態時出錯，應保留原始錯誤
    @Test
    void failedStateUpdateShouldPreserveOriginalError() {

        OrderNotificationOutbox event =
                claimedEvent(TOKEN);

        when(claimService.claim(ORDER_ID))
                .thenReturn(event);

        doThrow(new IllegalStateException("發送失敗"))
                .when(sender).send(event);

        when(completionService.markFailed(
                ORDER_ID,
                TOKEN,
                "發送失敗"
        )).thenThrow(
                new IllegalStateException("資料庫更新失敗")
        );

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> dispatcher.dispatchOne(ORDER_ID)
        );

        assertEquals("發送失敗", ex.getMessage());
        assertEquals(1, ex.getSuppressed().length);

        assertEquals(
                "資料庫更新失敗",
                ex.getSuppressed()[0].getMessage()
        );
    }

    // 測試 9：逾時恢復後派送失敗，必須使用新 Token
    @Test
    void recoveredEventFailureShouldUseNewToken() {

        String newToken = "token-BBB";

        OrderNotificationOutbox event =
                claimedEvent(newToken);

        when(claimService.claim(ORDER_ID))
                .thenReturn(null);

        when(recoveryService.recoverExpired(ORDER_ID))
                .thenReturn(event);

        doThrow(new IllegalStateException("發送失敗"))
                .when(sender).send(event);

        when(completionService.markFailed(
                ORDER_ID,
                newToken,
                "發送失敗"
        )).thenReturn(true);

        assertThrows(
                IllegalStateException.class,
                () -> dispatcher.dispatchOne(ORDER_ID)
        );

        verify(completionService).markFailed(
                ORDER_ID,
                newToken,
                "發送失敗"
        );

        // 不可以使用舊 Token 修改資料
        verify(completionService, never()).markFailed(
                eq(ORDER_ID),
                eq(TOKEN),
                anyString()
        );
    }
}
