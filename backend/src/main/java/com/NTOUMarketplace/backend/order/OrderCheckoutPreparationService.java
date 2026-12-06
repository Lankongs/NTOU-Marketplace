
package com.NTOUMarketplace.backend.order;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderCheckoutPreparationService {

    private final OrderCheckoutValidator validator;
    private final ProductRepository productRepository;
    private final SellerShippingSettingsService shippingService;

    // Spring Boot 自動提供需要的三個元件
    public OrderCheckoutPreparationService(
            OrderCheckoutValidator validator,
            ProductRepository productRepository,
            SellerShippingSettingsService shippingService) {

        this.validator = validator;
        this.productRepository = productRepository;
        this.shippingService = shippingService;
    }

    // 單件商品的結帳金額快照
    public record PreparedItem(
            String productId,
            String name,
            int unitPrice,
            int quantity
    ) {
    }

    // 單一賣家的訂單預覽
    public record PreparedOrder(
            Long sellerId,
            String shippingCode,
            int shippingFee,
            int subtotal,
            int totalAmount,
            List<PreparedItem> items
    ) {
    }

    // 檢查結帳內容，並計算每位賣家的訂單金額
    // 這個方法只讀取資料，不建立正式訂單
    public List<PreparedOrder> prepare(
            CreateOrderRequest request,
            Long buyerId) {

        // 第一步：使用已完成的 Validator 檢查商品
        validator.validateProducts(request, buyerId);

        List<PreparedOrder> results = new ArrayList<>();

        // 確保同一位賣家不會被拆成多個群組
        Set<Long> checkedSellerIds = new HashSet<>();

        // 第二步：逐一處理前端提供的賣家群組
        for (CreateOrderRequest.Group group : request.groups()) {

            List<PreparedItem> preparedItems = new ArrayList<>();
            Long sellerId = null;
            int subtotal = 0;

            // 第三步：從資料庫取得商品的真正價格
            for (CreateOrderRequest.Item item : group.items()) {

                Product product = productRepository
                        .findById(item.productId())
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "結帳商品資料已變更，請重新整理"));

                // 防止兩次讀取之間，商品資料發生變化
                if (product.getSellerId() == null
                        || product.getPrice() == null
                        || product.getPrice() < 0
                        || product.getQuantity() == null
                        || product.getQuantity() < item.quantity()
                        || !"direct".equals(product.getType())
                        || !"selling".equals(product.getStatus())
                        || product.getShipping() == null
                        || !product.getShipping()
                                .contains(group.shippingCode())) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "結帳商品資料已變更，請重新整理");
                }

                if (product.getSellerId().equals(buyerId)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "不能購買自己的商品");
                }

                if (sellerId == null) {
                    sellerId = product.getSellerId();
                } else if (!sellerId.equals(product.getSellerId())) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品賣家已變更，請重新結帳");
                }

                try {
                    // 單價乘以數量，再累加到商品小計
                    int itemTotal = Math.multiplyExact(
                            product.getPrice(), item.quantity());

                    subtotal = Math.addExact(subtotal, itemTotal);

                } catch (ArithmeticException ex) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "訂單金額超出允許範圍");
                }

                preparedItems.add(new PreparedItem(
                        item.productId(),
                        product.getName(),
                        product.getPrice(),
                        item.quantity()
                ));
            }

            // 同一賣家只能產生一張訂單
            if (!checkedSellerIds.add(sellerId)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "同一位賣家的商品必須合併成一張訂單");
            }

            // 第四步：取得賣家儲存在 MongoDB 的運費
            int shippingFee = shippingService.getShippingFee(
                    sellerId, group.shippingCode());

            int totalAmount;

            try {
                totalAmount = Math.addExact(subtotal, shippingFee);
            } catch (ArithmeticException ex) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "訂單總金額超出允許範圍");
            }

            // 第五步：產生這位賣家的訂單預覽
            results.add(new PreparedOrder(
                    sellerId,
                    group.shippingCode(),
                    shippingFee,
                    subtotal,
                    totalAmount,
                    List.copyOf(preparedItems)
            ));
        }

        return List.copyOf(results);
    }
}
