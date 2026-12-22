
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.ExceptionHandler;
import java.util.ArrayList;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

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
    private final OrderCheckoutPreparationService preparationService;

    
    public OrderController(
            OrderService orderService,
            MemberRepository memberRepository,
            OrderCreationService orderCreationService,
            OrderDetailService orderDetailService,
            OrderCheckoutPreparationService preparationService) {

        this.orderService = orderService;
        this.memberRepository = memberRepository;
        this.orderCreationService = orderCreationService;
        this.orderDetailService = orderDetailService;
        this.preparationService = preparationService;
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


    // 買家訂單的 API 回應
    // 保留原本的訂單欄位，額外提供賣家顯示名稱
    public record PurchaseOrderView(
            @JsonUnwrapped Order order,
            String sellerDisplayName
    ) {
    }

    // 取得訂單顯示用的賣家名稱
    // 不修改 MongoDB 中的原始訂單
    private PurchaseOrderView toPurchaseOrderView(Order order) {

        String sellerName = order.getSellerName();

        // 舊訂單沒有儲存賣家名稱時，查詢會員資料
        if (sellerName == null || sellerName.isBlank()) {

            Long sellerId = order.getSellerId();

            if (sellerId == null) {
                sellerName = "賣家資訊未提供";
            } else {
                sellerName = memberRepository.findById(sellerId)
                        .map(MemberRepository.Member::displayName)
                        .filter(name ->
                                name != null && !name.isBlank())
                        .orElse("賣家 #" + sellerId);
            }
        }

        return new PurchaseOrderView(order, sellerName);
    }



    // ==========================================
    // 結帳預覽 API
    // POST /api/orders/preview
    //
    // 只驗證、查詢與計算金額。
    // 不建立訂單，不扣除庫存。
    // ==========================================

    
    // 單件商品的預覽資料
    public record CheckoutPreviewItem(
            String productId,
            int unitPrice,
            int quantity
    ) {
    }

    // 單一賣家的試算結果
    public record CheckoutPreviewGroup(
            Long sellerId,
            String shippingCode,
            int shippingFee,
            int subtotal,
            int totalAmount,
            List<CheckoutPreviewItem> items
    ) {
    }


    // 整次結帳的試算結果
    public record CheckoutPreviewResponse(
            List<CheckoutPreviewGroup> groups,
            long totalAmount
    ) {
    }

    
    // ==========================================
    // 正式結帳預覽
    // POST /api/orders/preview
    // 必須檢查完整配送資料
    // ==========================================
    @PostMapping("/preview")
    public CheckoutPreviewResponse previewOrders(
            Authentication auth,
            @Valid @RequestBody CreateOrderRequest request) {

        Long buyerId = getCurrentMemberId(auth);

        CheckoutAccess.check(memberRepository, request, buyerId, buyerId, false);
        var preparedOrders = preparationService.prepare(
                request,
                buyerId
        );

        preparedOrders.forEach(group ->
                CheckoutAccess.check(memberRepository, request, buyerId, group.sellerId(), false));
        return buildPreviewResponse(preparedOrders);
    }

    // ==========================================
    // 即時金額試算
    // POST /api/orders/estimate
    // 不要求先填完配送資料
    // ==========================================
    @PostMapping("/estimate")
    public CheckoutPreviewResponse estimateOrders(
            Authentication auth,
            @Valid @RequestBody CreateOrderRequest request) {

        Long buyerId = getCurrentMemberId(auth);

        CheckoutAccess.check(memberRepository, request, buyerId, buyerId, false);
        var preparedOrders = preparationService.estimate(
                request,
                buyerId
        );

        preparedOrders.forEach(group ->
                CheckoutAccess.check(memberRepository, request, buyerId, group.sellerId(), false));
        return buildPreviewResponse(preparedOrders);
    }

    
    // 將後端最新試算結果轉成 API 回應
    private CheckoutPreviewResponse buildPreviewResponse(
            List<OrderCheckoutPreparationService.PreparedOrder> preparedOrders) {

        List<CheckoutPreviewGroup> groups = new ArrayList<>();
        long grandTotal = 0;

        for (OrderCheckoutPreparationService.PreparedOrder prepared
                : preparedOrders) {

            // 整理每件商品的最新單價與數量
            List<CheckoutPreviewItem> items = new ArrayList<>();

            for (OrderCheckoutPreparationService.PreparedItem item
                    : prepared.items()) {

                items.add(new CheckoutPreviewItem(
                        item.productId(),
                        item.unitPrice(),
                        item.quantity()
                ));
            }

            // 建立單一賣家的預覽結果
            groups.add(new CheckoutPreviewGroup(
                    prepared.sellerId(),
                    prepared.shippingCode(),
                    prepared.shippingFee(),
                    prepared.subtotal(),
                    prepared.totalAmount(),
                    List.copyOf(items)
            ));

            // 累加所有賣家的總金額
            grandTotal = Math.addExact(
                    grandTotal,
                    prepared.totalAmount()
            );
        }

        return new CheckoutPreviewResponse(
                List.copyOf(groups),
                grandTotal
        );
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

        // 必須在建立訂單交易「之前」先登記 UUID（可被查詢/取消）。
        CheckoutAccess.check(memberRepository, request, buyer.id(), buyer.id(), false);
        orderCreationService.registerCheckoutAttempt(buyer.id(), requestKey);

        // 呼叫下單 Service
        try {
            return orderCreationService.createOrders(request, buyer.id(), buyerName, requestKey);
        } catch (ResponseStatusException ex) {
            if (ex.getStatusCode().value() == 409) {
                // 建單交易已回滾，註銷成功後才通知買家可以重新確認。
                orderCreationService.cancelDeniedAttempt(buyer.id(), requestKey);
                throw new CheckoutConflict(requestKey, ex);
            }
            if (ex.getStatusCode().value() == 403) {
                orderCreationService.cancelDeniedAttempt(buyer.id(), requestKey);
            }
            throw ex;
        }
    }


    // ==========================================
    private static class CheckoutConflict extends ResponseStatusException {
        private final String requestKey;

        CheckoutConflict(String requestKey, ResponseStatusException cause) {
            super(HttpStatus.CONFLICT, cause.getReason(), cause);
            this.requestKey = requestKey;
        }
    }

    @ExceptionHandler(CheckoutConflict.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> checkoutConflict(CheckoutConflict conflict) {
        return Map.of("message", conflict.getReason() == null
                ? "商品資料已變更，請重新確認訂單" : conflict.getReason(),
                "cancelledRequestKey", conflict.requestKey);
    }

    // 原有功能：查詢購買訂單
    // GET /api/orders/purchases
    // ==========================================

    
    @GetMapping("/purchases")
    public List<PurchaseOrderView> getPurchases(
            Authentication auth,
            @RequestParam(required = false) String status) {

        Long buyerId = getCurrentMemberId(auth);

        List<Order> orders;

        if (status == null || status.isBlank()) {
            orders = orderService.getBuyerOrders(buyerId);
        } else {
            orders = orderService.getBuyerOrdersByStatus(
                    buyerId, status);
        }

        // 將訂單轉成買家畫面使用的資料
        // 舊訂單沒有 sellerName 時，補查會員顯示名稱
        return orders.stream()
                .map(this::toPurchaseOrderView)
                .toList();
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
