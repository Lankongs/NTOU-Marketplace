
package com.NTOUMarketplace.backend.cart;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.order.OrderItem;

import org.springframework.stereotype.Service;

@Service
public class CartOrderSyncService {

    private final CartRepository cartRepository;

    public CartOrderSyncService(
            CartRepository cartRepository) {

        this.cartRepository = cartRepository;
    }

    // ========================================
    // 下單成功時，扣除購物車商品數量
    // 必須由訂單建立的 Transaction 內呼叫
    // ========================================
    public void deductPurchasedItems(
            Long buyerId,
            List<Order> orders) {

        if (buyerId == null || orders == null || orders.isEmpty()) {
            return;
        }

        // 查詢買家的購物車
        // 沒有購物車代表可能是直接購買，不需要修改
        Cart cart = cartRepository.findByUserId(buyerId)
                .orElse(null);

        if (cart == null ||
                cart.getItems() == null ||
                cart.getItems().isEmpty()) {
            return;
        }

        // ====================================
        // 1. 統計這次購買的商品與數量
        // ====================================
        Map<String, Integer> purchased = new HashMap<>();

        for (Order order : orders) {

            if (order == null ||
                    !buyerId.equals(order.getBuyerId())) {
                throw new IllegalStateException(
                        "訂單買家資料不正確");
            }

            for (OrderItem item : order.getItems()) {

                purchased.merge(
                        item.getProductId(),
                        item.getQuantity(),
                        Math::addExact
                );
            }
        }

        // ====================================
        // 2. 計算購物車剩餘商品
        // ====================================
        List<CartItem> remaining = new ArrayList<>();

        boolean changed = false;

        for (CartItem cartItem : cart.getItems()) {

            String productId = cartItem.getProductId();

            int purchasedQuantity =
                    purchased.getOrDefault(productId, 0);

            // 未購買的商品保持不變
            // 現階段訂單只使用預設規格
            if (purchasedQuantity <= 0 ||
                    !"default".equals(cartItem.getVariant())) {

                remaining.add(cartItem);
                continue;
            }

            int cartQuantity = cartItem.getQuantity();

            // 實際從這筆購物車項目扣除的數量
            int deducted = Math.min(
                    cartQuantity,
                    purchasedQuantity
            );

            int newQuantity = cartQuantity - deducted;

            purchased.put(
                    productId,
                    purchasedQuantity - deducted
            );

            changed = true;

            // 還有剩餘數量，保留商品
            if (newQuantity > 0) {

                cartItem.setQuantity(newQuantity);
                remaining.add(cartItem);
            }

            // newQuantity == 0 時，不加入 remaining
            // 就等於從購物車移除
        }

        // ====================================
        // 3. 將結果寫回 MongoDB
        // ====================================
        if (changed) {

            cart.setItems(remaining);

            cartRepository.save(cart);
        }
    }
}
