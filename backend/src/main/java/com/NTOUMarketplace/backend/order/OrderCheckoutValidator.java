
package com.NTOUMarketplace.backend.order;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class OrderCheckoutValidator {

    // 前端目前支援的四種配送方式
    private static final Set<String> ALLOWED_SHIPPING_METHODS =
            Set.of("meet", "seven", "family", "post");

    private final ProductRepository productRepository;

    // 由 Spring Boot 提供商品資料庫操作工具
    public OrderCheckoutValidator(
            ProductRepository productRepository) {

        this.productRepository = productRepository;
    }

    // 檢查一次結帳中所有商品是否符合購買條件
    public void validateProducts(
            CreateOrderRequest request,
            Long buyerId) {

        // 檢查買家是否有效
        if (buyerId == null || buyerId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入");
        }

        // 結帳請求不能沒有商品群組
        if (request == null
                || request.groups() == null
                || request.groups().isEmpty()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "沒有結帳商品");
        }

        // 記錄已經處理過的商品，避免重複下單
        Set<String> checkedProductIds = new HashSet<>();

        // 逐一檢查每位賣家的商品群組
        for (CreateOrderRequest.Group group : request.groups()) {

            // 每個群組都必須有商品
            if (group == null
                    || group.items() == null
                    || group.items().isEmpty()) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "訂單商品不可為空");
            }

            // 檢查買家選擇的配送方式是否合法
            String shippingCode = group.shippingCode();

            if (shippingCode == null
                    || !ALLOWED_SHIPPING_METHODS.contains(shippingCode)) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "不支援的配送方式");
            }

            // 同一個群組只能包含同一位賣家的商品
            Long groupSellerId = null;

            // 逐一檢查群組中的每件商品
            for (CreateOrderRequest.Item item : group.items()) {

                // 商品 ID 與購買數量必須有效
                if (item == null
                        || item.productId() == null
                        || item.productId().isBlank()
                        || item.quantity() == null
                        || item.quantity() < 1) {

                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "商品資料不正確");
                }

                // 同一商品不可重複出現在結帳請求
                if (!checkedProductIds.add(item.productId())) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "商品重複提交");
                }

                // 從 MongoDB 查詢真正的商品資料
                Product product = productRepository
                        .findById(item.productId())
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "商品不存在"));

                // 商品必須支援買家選擇的配送方式
                if (!OrderShippingMethods.supports(
                        product.getShipping(),
                        shippingCode)) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品不支援選擇的配送方式");
                }

                if ("auction".equals(product.getType())) {
                    if (!AuctionCheckout.won(product,buyerId) || item.quantity()!=1
                            || request.groups().size()!=1 || group.items().size()!=1)
                        throw new ResponseStatusException(HttpStatus.CONFLICT,"得標商品僅限得標者單獨下單一次");
                } else {
                if (!"direct".equals(product.getType())) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "此商品不是直購商品");
                }

                // 商品必須仍在販售中
                if (!"selling".equals(product.getStatus())) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品目前無法購買");
                }

                // 商品價格必須有效
                if (product.getPrice() == null
                        || product.getPrice() < 0) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品價格不正確");
                }

                // 商品庫存必須足夠
                if (product.getQuantity() == null
                        || product.getQuantity() < item.quantity()) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品庫存不足");
                }

                }
                // 取得真正的賣家 ID
                Long sellerId = product.getSellerId();

                // 商品必須有賣家
                if (sellerId == null) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品缺少賣家資訊");
                }

                // 買家不能購買自己上架的商品
                if (Objects.equals(buyerId, sellerId)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "不能購買自己的商品");
                }

                // 同一張訂單內必須都是同一位賣家的商品
                if (groupSellerId == null) {

                    groupSellerId = sellerId;

                } else if (!groupSellerId.equals(sellerId)) {

                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "同一張訂單不可包含不同賣家的商品");
                }
            }
        }
    }
}
