
package com.NTOUMarketplace.backend.order;

import java.util.List;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;
    private final MemberRepository memberRepository;

    // 透過建構子取得訂單服務與會員資料存取工具
    public OrderController(
            OrderService orderService,
            MemberRepository memberRepository) {

        this.orderService = orderService;
        this.memberRepository = memberRepository;
    }

    // 從 Spring Security 的登入資訊取得目前會員 ID
    private Long getCurrentMemberId(Authentication auth) {

        // 沒有登入時，不允許查詢訂單
        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "請先登入");
        }

        // 透過登入帳號查詢會員資料
        var member = memberRepository.find(auth.getName())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "找不到登入會員"));

        return member.id();
    }

    // 查詢目前會員的購買訂單
    // GET /api/orders/purchases
    @GetMapping("/purchases")
    public List<Order> getPurchases(
            Authentication auth,
            @RequestParam(required = false) String status) {

        Long buyerId = getCurrentMemberId(auth);

        // 沒有指定狀態：查詢所有購買訂單
        if (status == null || status.isBlank()) {
            return orderService.getBuyerOrders(buyerId);
        }

        // 有指定狀態：依狀態篩選
        return orderService.getBuyerOrdersByStatus(
                buyerId, status);
    }

    // 查詢目前會員的銷售訂單
    // GET /api/orders/sales
    @GetMapping("/sales")
    public List<Order> getSales(
            Authentication auth,
            @RequestParam(required = false) String status) {

        Long sellerId = getCurrentMemberId(auth);

        // 沒有指定狀態：查詢所有銷售訂單
        if (status == null || status.isBlank()) {
            return orderService.getSellerOrders(sellerId);
        }

        // 有指定狀態：依狀態篩選
        return orderService.getSellerOrdersByStatus(
                sellerId, status);
    }
}
