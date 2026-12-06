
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

            // 配送方式，例如 meet、seven、family、post
            @NotBlank
            String shippingCode,

            // 面交地點、門市資訊或收件地址等
            Map<String, String> shippingInfo

    ) {
    }

    // 每項商品的購買資料
    public record Item(

            // 商品 ID
            @NotBlank
            String productId,

            // 購買數量必須至少為 1
            @NotNull
            @Min(1)
            Integer quantity

    ) {
    }
}
