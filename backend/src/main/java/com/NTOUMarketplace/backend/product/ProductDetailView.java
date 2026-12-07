package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import java.util.List;

/**
 * 單筆商品詳情頁用的回應 DTO：
 * 包含完整商品介紹與競標規則欄位，並附帶 serverTime 供前端校準時間。
 */
public record ProductDetailView(
        String id,
        String type,
        String name,
        String desc,
        List<String> shipping,
        String image,
        List<String> tags,
        String status,
        Integer price,
        Integer quantity,
        Integer startPrice,
        Integer currentPrice,
        Integer bidIncrement,
        Instant endTime,
        Integer restrictedMinutes,
        Instant serverTime) {

    public static ProductDetailView from(Product product, Instant serverTime) {
        return new ProductDetailView(
            product.getId(),
            product.getType(),
            product.getName(),
            product.getDesc(),
            product.getShipping(),
            product.getImage(),
            product.getTags(),
            product.getStatus(),
            product.getPrice(),
            product.getQuantity(),
            product.getStartPrice(),
            product.getCurrentPrice(),
            product.getBidIncrement(),
            product.getEndTime(),
            product.getRestrictedMinutes(),
            serverTime
        );
    }
}
