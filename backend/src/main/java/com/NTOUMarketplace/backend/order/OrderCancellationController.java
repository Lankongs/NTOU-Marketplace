
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/orders")
public class OrderCancellationController {

    private final MemberRepository memberRepository;
    private final OrderCancellationService cancellationService;

    public OrderCancellationController(
            MemberRepository memberRepository,
            OrderCancellationService cancellationService) {

        this.memberRepository = memberRepository;
        this.cancellationService = cancellationService;
    }

    // 前端取消訂單時需要提供的資料
    public record CancelOrderRequest(
            @NotBlank(message = "請填寫取消原因")
            @Size(max = 200, message = "取消原因不能超過 200 個字元")
            String reason
    ) {
    }

    // ==========================================
    // POST /api/orders/{orderId}/cancel
    // 買家或賣家提出取消訂單申請
    // 不直接取消訂單，也不恢復庫存
    // ==========================================

    @PostMapping("/{orderId}/cancel")
    public Order cancelOrder(
            Authentication auth,
            @PathVariable String orderId,
            @Valid @RequestBody CancelOrderRequest request) {

        // 第一步：確認是否已登入
        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入"
            );
        }

        // 第二步：查詢真正的登入會員
        // 不接受前端自行提供 buyerId
        var member = memberRepository
                .find(auth.getName())
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED,
                                "找不到登入會員"
                        )
                );

        // 第三步：呼叫已經完成的取消訂單 Service
        // Service 會檢查訂單權限、狀態和庫存
        // 並透過 MongoDB Transaction 更新資料
        return cancellationService.cancelOrder(
                orderId,
                member.id(),
                request.reason()
        );
    }


    // ==========================================
    // 回覆取消訂單申請
    // decision: approve 或 reject
    // ==========================================

    public record CancelResponseRequest(
            @NotBlank(message = "請選擇取消回覆")
            String decision
    ) {
    }

    // POST /api/orders/{orderId}/cancel/respond
    @PostMapping("/{orderId}/cancel/respond")
    public Order respondCancellation(
            Authentication auth,
            @PathVariable String orderId,
            @Valid @RequestBody CancelResponseRequest request) {

        // 第一步：檢查是否登入
        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入");
        }

        // 第二步：從登入狀態取得真正的會員 ID
        var member = memberRepository
                .find(auth.getName())
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED,
                                "找不到登入會員")
                );

        // 第三步：交由 Service 驗證及處理
        return cancellationService.respondCancellation(
                orderId,
                member.id(),
                request.decision()
        );
    }


}
