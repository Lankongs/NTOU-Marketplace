
package com.NTOUMarketplace.backend.cart;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/cart")
public class CartController {

    private final CartService cartService;
    private final MemberRepository memberRepository;

    public CartController(
            CartService cartService,
            MemberRepository memberRepository) {

        this.cartService = cartService;
        this.memberRepository = memberRepository;
    }

    // ========================================
    // 前端傳送的資料格式
    // ========================================

    // 加入購物車
    public record AddCartItemRequest(
            @NotBlank String productId,
            @NotNull @Min(1) Integer quantity
    ) {
    }

    // 修改購物車數量
    public record UpdateQuantityRequest(
            @NotNull @Min(0) Integer quantity
    ) {
    }

    // ========================================
    // 取得目前登入會員的 ID
    // ========================================
    private Long getCurrentMemberId(Authentication auth) {

        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入");
        }

        return memberRepository.find(auth.getName())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "找不到登入會員"))
                .id();
    }

    // ========================================
    // GET /api/cart
    // 取得自己的購物車
    // ========================================
    @GetMapping
    public Cart getCart(Authentication auth) {

        Long userId = getCurrentMemberId(auth);

        return cartService.getCart(userId);
    }

    // ========================================
    // GET /api/cart/details
    // 取得購物車完整商品資訊
    // ========================================
    @GetMapping("/details")
    public CartDetailsView getCartDetails(Authentication auth) {
    
        Long userId = getCurrentMemberId(auth);
    
        return cartService.getCartDetails(userId);
    }

    // ========================================
    // POST /api/cart/items
    // 加入商品
    // ========================================
    @PostMapping("/items")
    public Cart addItem(
            Authentication auth,
            @Valid @RequestBody AddCartItemRequest request) {

        Long userId = getCurrentMemberId(auth);

        return cartService.addItem(
                userId,
                request.productId(),
                request.quantity()
        );
    }

    // ========================================
    // PUT /api/cart/items/{productId}
    // 修改購物車數量
    // ========================================
    @PutMapping("/items/{productId}")
    public Cart updateQuantity(
            Authentication auth,
            @PathVariable String productId,
            @Valid @RequestBody UpdateQuantityRequest request) {

        Long userId = getCurrentMemberId(auth);

        return cartService.updateQuantity(
                userId,
                productId,
                request.quantity()
        );
    }

    // ========================================
    // DELETE /api/cart/items/{productId}
    // 刪除購物車商品
    // ========================================
    @DeleteMapping("/items/{productId}")
    public Cart removeItem(
            Authentication auth,
            @PathVariable String productId) {

        Long userId = getCurrentMemberId(auth);

        return cartService.removeItem(userId, productId);
    }
}
