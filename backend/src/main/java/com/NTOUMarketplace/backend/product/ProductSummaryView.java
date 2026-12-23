package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import java.util.List;

/**
 * 首頁商品列表用的輕量回應 DTO：
 * 僅回傳卡片渲染所需欄位、截短過長的商品介紹，並排除內部與詳情專屬欄位。
 */
public record ProductSummaryView(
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
        Instant endTime) {

    static final int MAX_DESC_PREVIEW_LENGTH = 80;

    public static ProductSummaryView from(Product product) {
        return new ProductSummaryView(
            product.getId(),
            product.getType(),
            product.getName(),
            abbreviateDesc(product.getDesc()),
            product.getShipping(),
            product.getImage(),
            product.getTags(),
            product.getStatus(),
            product.getPrice(),
            product.getQuantity(),
            product.getStartPrice(),
            product.getCurrentPrice(),
            product.getEndTime()
        );
    }

    private static String abbreviateDesc(String desc) {
        if (desc == null) {
            return null;
        }
        String trimmed = desc.trim();
        int codePoints = trimmed.codePointCount(0, trimmed.length());
        if (codePoints <= MAX_DESC_PREVIEW_LENGTH) {
            return trimmed;
        }
        int endIndex = trimmed.offsetByCodePoints(0, MAX_DESC_PREVIEW_LENGTH);
        return trimmed.substring(0, endIndex) + "…";
    }
}
