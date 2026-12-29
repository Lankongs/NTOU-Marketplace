package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import java.util.List;

/**
 * 單筆商品詳情頁用的回應 DTO：
 * 包含完整商品介紹、競標規則欄位與安全衍生狀態，不暴露賣家或出價者內部會員 ID。
 */
public record ProductDetailView(
        String id,
        String type,
        String name,
        String desc,
        List<String> shipping,
        String image,
        List<String> additionalImages,
        List<String> tags,
        String status,
        Integer price,
        Integer quantity,
        Integer startPrice,
        Integer currentPrice,
        Integer bidIncrement,
        Instant startTime,
        Instant endTime,
        Integer restrictedMinutes,
        int bidCount,
        boolean hasParticipated,
        boolean isHighestBidder,
        boolean auctionOrdered,
        Instant serverTime,
        boolean ownedByRequester, String sellerName) {

    public static ProductDetailView from(Product product, Long requesterId, Instant serverTime) {
        return from(product, requesterId, serverTime, null);
    }

    public static ProductDetailView from(Product product, Long requesterId, Instant serverTime, String sellerName) {
        int count = product.getBidCount() != null ? product.getBidCount() : 0;
        boolean participated = requesterId != null
            && product.getParticipantIds() != null
            && product.getParticipantIds().contains(requesterId);
        boolean highest = requesterId != null
            && requesterId.equals(product.getHighestBidderId());

        return new ProductDetailView(
            product.getId(),
            product.getType(),
            product.getName(),
            product.getDesc(),
            product.getShipping(),
            product.getImage(),
            product.getAdditionalImages(),
            product.getTags(),
            product.getStatus(),
            product.getPrice(),
            product.getQuantity(),
            product.getStartPrice(),
            product.getCurrentPrice(),
            product.getBidIncrement(),
            product.getStartTime(),
            product.getEndTime(),
            product.getRestrictedMinutes(),
            count,
            participated,
            highest,
            highest && product.isAuctionOrdered(),
            serverTime,
            // 畫面可隱藏自己的聯絡入口，無須取得賣家會員 ID。
            requesterId != null && requesterId.equals(product.getSellerId()), sellerName
        );
    }
}
