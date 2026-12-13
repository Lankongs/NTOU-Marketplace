
package com.NTOUMarketplace.backend.cart;

import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.order.OrderItem;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CartOrderSyncServiceTest {

    private final CartRepository cartRepository =
            mock(CartRepository.class);

    private final CartOrderSyncService cartOrderSyncService =
            new CartOrderSyncService(cartRepository);

    // ========================================
    // 建立模擬訂單
    // ========================================
    private Order createMockOrder(
            Long buyerId,
            List<OrderItem> items) {

        Order order = mock(Order.class);

        when(order.getBuyerId()).thenReturn(buyerId);
        when(order.getItems()).thenReturn(items);

        return order;
    }

    // ========================================
    // T-01、T-02、T-03
    // 測試部分扣除、全部移除、保留其他商品
    // ========================================
    @Test
    void shouldDeductOnlyPurchasedQuantities() {

        Long buyerId = 2L;

        // 購物車原本有三種商品
        Cart cart = new Cart(buyerId);

        cart.setItems(new ArrayList<>(List.of(
                new CartItem("A", "default", 5),
                new CartItem("B", "default", 3),
                new CartItem("C", "default", 2)
        )));

        when(cartRepository.findByUserId(buyerId))
                .thenReturn(Optional.of(cart));

        // 本次訂單：購買 A 兩件、B 三件
        Order order = createMockOrder(
                buyerId,
                List.of(
                        new OrderItem(
                                "A", null, "商品A", null, 100, 2
                        ),
                        new OrderItem(
                                "B", null, "商品B", null, 200, 3
                        )
                )
        );

        // 執行購物車同步
        cartOrderSyncService.deductPurchasedItems(
                buyerId,
                List.of(order)
        );

        // B 全數購買，應該被移除
        assertEquals(2, cart.getItems().size());

        // A 原本 5 件，購買 2 件，剩下 3 件
        assertEquals(
                "A",
                cart.getItems().get(0).getProductId()
        );

        assertEquals(
                3,
                cart.getItems().get(0).getQuantity()
        );

        // C 沒有購買，維持 2 件
        assertEquals(
                "C",
                cart.getItems().get(1).getProductId()
        );

        assertEquals(
                2,
                cart.getItems().get(1).getQuantity()
        );

        // 確認有呼叫 Repository 儲存
        verify(cartRepository).save(cart);
    }

    // ========================================
    // T-04
    // 沒有購物車也可以直接購買
    // ========================================
    @Test
    void shouldAllowDirectPurchaseWithoutCart() {

        Long buyerId = 2L;

        // 模擬買家沒有購物車
        when(cartRepository.findByUserId(buyerId))
                .thenReturn(Optional.empty());

        cartOrderSyncService.deductPurchasedItems(
                buyerId,
                List.of(mock(Order.class))
        );

        // 不應新增或修改購物車
        verify(cartRepository, never())
                .save(any(Cart.class));
    }

    // ========================================
    // T-05
    // 不允許使用別人的訂單修改購物車
    // ========================================
    @Test
    void shouldRejectOrderFromDifferentBuyer() {

        Long buyerId = 2L;

        Cart cart = new Cart(buyerId);

        cart.setItems(new ArrayList<>(List.of(
                new CartItem("A", "default", 5)
        )));

        when(cartRepository.findByUserId(buyerId))
                .thenReturn(Optional.of(cart));

        // 這筆訂單屬於會員 3，不是會員 2
        Order wrongOrder = mock(Order.class);

        when(wrongOrder.getBuyerId()).thenReturn(3L);

        assertThrows(
                IllegalStateException.class,
                () -> cartOrderSyncService.deductPurchasedItems(
                        buyerId,
                        List.of(wrongOrder)
                )
        );

        // 發生錯誤時不應儲存購物車
        verify(cartRepository, never())
                .save(any(Cart.class));
    }
}
