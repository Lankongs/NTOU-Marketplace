
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import jakarta.validation.Valid;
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
public class OrderStatusController {

    private final MemberRepository memberRepository;
    private final OrderStatusService statusService;

    public OrderStatusController(
            MemberRepository memberRepository,
            OrderStatusService statusService) {

        this.memberRepository = memberRepository;
        this.statusService = statusService;
    }

    // ==========================================
    // 共用方法：取得真正登入會員的 ID
    // ==========================================

    private Long getCurrentMemberId(Authentication auth) {

        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入"
            );
        }

        var member = memberRepository
                .find(auth.getName())
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED,
                                "找不到登入會員"
                        )
                );

        return member.id();
    }

    // ==========================================
    // 賣家確認收款
    // POST /api/orders/{orderId}/confirm-payment
    // ==========================================

    @PostMapping("/{orderId}/confirm-payment")
    public Order confirmPayment(
            Authentication auth,
            @PathVariable String orderId) {

        Long memberId = getCurrentMemberId(auth);

        // Service 會確認會員是不是訂單賣家
        // 並檢查付款與出貨狀態
        return statusService.confirmPayment(
                orderId,
                memberId
        );
    }

    // ==========================================
    // 出貨時前端可傳送的資料
    // ==========================================

    public record ShipOrderRequest(

            @Size(
                    max = 100,
                    message = "物流追蹤碼不可超過 100 個字元"
            )
            String trackingNumber

    ) {
    }

    // ==========================================
    // 賣家確認出貨或面交交付
    // POST /api/orders/{orderId}/ship
    // ==========================================

    @PostMapping("/{orderId}/ship")
    public Order shipOrder(
            Authentication auth,
            @PathVariable String orderId,
            @Valid @RequestBody ShipOrderRequest request) {

        Long memberId = getCurrentMemberId(auth);

        // 面交訂單可以沒有物流追蹤碼
        // 其他配送方式是否需要追蹤碼
        // 由 Service 依訂單配送方式決定
        return statusService.shipOrder(
                orderId,
                memberId,
                request.trackingNumber()
        );
    }

    // ==========================================
    // 賣家已自行確認取件或簽收後，通知買家
    // ==========================================

    public record ArrivalRequest(boolean receiptVerified) {}

    @PostMapping("/{orderId}/notify-arrival")
    public Order notifyArrival(Authentication auth, @PathVariable String orderId,
                               @RequestBody ArrivalRequest request) {
        Long sellerId = getCurrentMemberId(auth);
        if (request == null || !request.receiptVerified()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請先確認物流已取件或簽收");
        }
        return statusService.notifyArrival(orderId, sellerId);
    }

    // 買家仍可主動確認收貨
    @PostMapping("/{orderId}/complete")
    public Order completeOrder(
            Authentication auth,
            @PathVariable String orderId) {

        Long memberId = getCurrentMemberId(auth);

        // Service 會確認會員是不是買家
        // 並檢查訂單是否已付款、已出貨
        return statusService.completeOrder(
                orderId,
                memberId
        );
    }
}
