
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

// 前端一次結帳的請求資料
public record CreateOrderRequest(

        // 一次結帳可以包含多個賣家的訂單群組
        @NotEmpty
        List<@NotNull @Valid Group> groups

) {

    // 單一賣家的結帳資料
    public record Group(

            // 這個群組要購買的商品
            @NotEmpty
            List<@NotNull @Valid Item> items,

            // 配送方式
            @NotBlank
            String shippingCode,

            // 配送資訊
            Map<String, String> shippingInfo,

            // 買家最後確認的運費
            @Min(0)
            Integer confirmedShippingFee

    ) {

        // 保留原本三個參數的建構方式
        // 讓既有預覽功能與測試不會立即壞掉
        public Group(
                List<Item> items,
                String shippingCode,
                Map<String, String> shippingInfo
        ) {
            this(
                    items,
                    shippingCode,
                    shippingInfo,
                    null
            );
        }
    }

    // 每項商品的購買資料
    public record Item(

            // 商品 ID
            @NotBlank
            String productId,

            // 購買數量
            @NotNull
            @Min(1)
            Integer quantity,

            // 買家最後確認的商品單價
            @Min(0)
            Integer confirmedUnitPrice

    ) {

        // 保留原本兩個參數的建構方式
        public Item(
                String productId,
                Integer quantity
        ) {
            this(
                    productId,
                    quantity,
                    null
            );
        }
    }
}
