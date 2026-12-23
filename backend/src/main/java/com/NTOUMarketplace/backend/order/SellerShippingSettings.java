
package com.NTOUMarketplace.backend.order;

import java.util.Map;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// 儲存賣家設定的各種配送方式運費
@Document(collection = "seller_shipping_settings")
public class SellerShippingSettings {

    // 賣家 ID，同時作為此筆設定的唯一識別碼
    @Id
    private Long sellerId;

    // 配送方式代碼與對應運費
    // 例如 meet: 0、seven: 60、family: 65、post: 80
    private Map<String, Integer> fees;

    // 供 MongoDB 讀取資料時使用
    public SellerShippingSettings() {
    }

    // 建立一筆賣家運費設定
    public SellerShippingSettings(
            Long sellerId,
            Map<String, Integer> fees) {

        this.sellerId = sellerId;
        this.fees = fees == null ? Map.of() : Map.copyOf(fees);
    }

    // 取得賣家 ID
    public Long getSellerId() {
        return sellerId;
    }

    // 取得所有已設定的運費
    public Map<String, Integer> getFees() {
        return fees == null ? Map.of() : Map.copyOf(fees);
    }
}
