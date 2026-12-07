
package com.NTOUMarketplace.backend.order;

import java.util.List;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PathVariable;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;
    private final MemberRepository memberRepository;

    // 新增：正式建立訂單的 Service
    private final OrderCreationService orderCreationService;
    private final OrderDetailService orderDetailService;

    
    public OrderController(
            OrderService orderService,
            MemberRepository memberRepository,
            OrderCreationService orderCreationService,
            OrderDetailService orderDetailService) {

        this.orderService = orderService;
        this.memberRepository = memberRepository;
        this.orderCreationService = orderCreationService;
        this.orderDetailService = orderDetailService;
    }


    // 從 Spring Security 取得目前登入會員的 ID
    
    // 取得目前登入會員的完整資料
    private MemberRepository.Member getCurrentMember(
            Authentication auth) {

        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入");
        }

        return memberRepository.find(auth.getName())
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED,
                                "找不到登入會員"));
    }

    // 原本的查詢 API 繼續使用會員 ID
    private Long getCurrentMemberId(Authentication auth) {
        return getCurrentMember(auth).id();
    }


    // ==========================================
    // 新增功能：正式建立訂單
    // POST /api/orders
    // ==========================================

    
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public List<Order> createOrders(
            Authentication auth,
            @Valid @RequestBody CreateOrderRequest request,
            @RequestHeader("X-Request-Key") String requestKey) {

        // 取得目前登入會員的完整資料
        MemberRepository.Member buyer = getCurrentMember(auth);

        // 檢查結帳請求識別碼
        if (requestKey == null || requestKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "缺少結帳請求識別碼");
        }

        // 使用會員的顯示名稱，而不是登入帳號
        String buyerName = buyer.displayName();

        // 呼叫下單 Service
        return orderCreationService.createOrders(
                request,
                buyer.id(),
                buyerName,
                requestKey
        );
    }


    // ==========================================
    // 原有功能：查詢購買訂單
    // GET /api/orders/purchases
    // ==========================================

    @GetMapping("/purchases")
    public List<Order> getPurchases(
            Authentication auth,
            @RequestParam(required = false) String status) {

        Long buyerId = getCurrentMemberId(auth);

        if (status == null || status.isBlank()) {
            return orderService.getBuyerOrders(buyerId);
        }

        return orderService.getBuyerOrdersByStatus(
                buyerId, status);
    }

    // ==========================================
    // 原有功能：查詢銷售訂單
    // GET /api/orders/sales
    // ==========================================

    @GetMapping("/sales")
    public List<Order> getSales(
            Authentication auth,
            @RequestParam(required = false) String status) {

        Long sellerId = getCurrentMemberId(auth);

        if (status == null || status.isBlank()) {
            return orderService.getSellerOrders(sellerId);
        }

        return orderService.getSellerOrdersByStatus(
                sellerId, status);
    }


    // ==========================================
    // 查詢指定訂單詳情
    // GET /api/orders/{orderId}
    // ==========================================

    @GetMapping("/{orderId}")
    public Order getOrderDetail(
            Authentication auth,
            @PathVariable String orderId) {

        // 取得目前登入會員 ID
        Long memberId = getCurrentMemberId(auth);

        // Service 負責查詢及權限限制
        return orderDetailService.getOrderDetail(
                orderId,
                memberId
        );
    }

}
