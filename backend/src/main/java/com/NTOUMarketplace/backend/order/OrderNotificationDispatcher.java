
package com.NTOUMarketplace.backend.order;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

// 統一處理通知的領取、恢復、派送及結果更新
// 暫時不加 @Service 或 @Scheduled
public class OrderNotificationDispatcher {

    private final OrderNotificationClaimService claimService;
    private final OrderNotificationRecoveryService recoveryService;
    private final OrderNotificationSender sender;
    private final OrderNotificationClaimCompletionService completionService;

    public OrderNotificationDispatcher(
            OrderNotificationClaimService claimService,
            OrderNotificationRecoveryService recoveryService,
            OrderNotificationSender sender,
            OrderNotificationClaimCompletionService completionService) {

        this.claimService = claimService;
        this.recoveryService = recoveryService;
        this.sender = sender;
        this.completionService = completionService;
    }

    // 處理指定訂單的通知
    // true：本次成功派送並更新為 sent
    // false：沒有取得通知處理權
    public boolean dispatchOne(String orderId) {

        // 第一步：檢查訂單 ID
        if (orderId == null || orderId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單 ID 不正確");
        }

        // 第二步：優先領取 pending 事件
        OrderNotificationOutbox event =
                claimService.claim(orderId);

        // 第三步：如果不是 pending，
        // 再嘗試恢復已逾時的 processing 事件
        if (event == null) {
            event = recoveryService.recoverExpired(orderId);
        }

        // 兩種方式都沒有領取成功，就跳過
        if (event == null) {
            return false;
        }

        // 第四步：檢查取得的事件是否正確
        String claimToken = event.getClaimToken();

        if (!orderId.equals(event.getId())
                || !orderId.equals(event.getOrderId())
                || !"processing".equals(event.getStatus())
                || claimToken == null
                || claimToken.isBlank()) {

            throw new IllegalStateException(
                    "通知領取結果不正確");
        }

        // 第五步：執行真正的通知派送
        try {
            sender.send(event);

        } catch (RuntimeException sendError) {

            // 通知失敗時，使用 Token 將狀態恢復為 pending
            try {
                boolean updated = completionService.markFailed(
                        orderId,
                        claimToken,
                        sendError.getMessage()
                );

                if (!updated) {
                    sendError.addSuppressed(
                            new IllegalStateException(
                                    "通知失敗，但原本的處理權已經失效"
                            )
                    );
                }

            } catch (RuntimeException updateError) {
                // 保留發送錯誤，也記錄更新狀態時的錯誤
                sendError.addSuppressed(updateError);
            }

            throw sendError;
        }

        // 第六步：通知已成功建立，
        // 使用本次 Token 將 Outbox 更新為 sent
        boolean completed = completionService.markSent(
                orderId,
                claimToken
        );

        if (!completed) {
            throw new IllegalStateException(
                    "通知已送交，但無法更新 Outbox 狀態"
            );
        }

        return true;
    }
}
