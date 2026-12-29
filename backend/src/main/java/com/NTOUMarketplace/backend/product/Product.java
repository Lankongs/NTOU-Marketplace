
package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "products")
public class Product {

    @Id
    private String id;
    private Long sellerId;

    // 舊文件缺少此欄位，編輯時仍適用原刊登規則。
    private boolean strictListing;
    public boolean isStrictListing() { return strictListing; }
    private String type;
    private String name;
    private String desc;
    private List<String> shipping;
    private String image;
    private List<String> additionalImages;

    private List<String> tags;
    private String status = "selling"; // 預設販售中

    // 競標管理狀態
    private boolean republished;
    public boolean isRepublished() { return republished; }
    private boolean auctionHold;
    public boolean isAuctionHold() { return auctionHold; }
    private boolean auctionClosed;
    public boolean isAuctionClosed() { return auctionClosed; }

    // 直購商品欄位
    private Integer price;
    private Integer quantity;

    // 競標商品欄位
    private Integer startPrice;
    private boolean auctionOrdered;
    public boolean isAuctionOrdered() { return auctionOrdered; }
    private Integer currentPrice; // 目前最高出價
    private Integer bidIncrement;
    private Instant startTime;
    void markStarted(Instant now) { startTime = now; }
    public Instant getStartTime() { return startTime; }
    private Instant endTime;
    private Integer restrictedMinutes;
    private Long highestBidderId; // 目前最高出價者 ID
    private Integer bidCount; // 累積出價次數
    private List<Long> participantIds; // 曾對此商品出價的不重複會員 ID 清單

    public Product() {
    }

    public static Product createDirect(
            Long sellerId,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer price,
            Integer quantity) {
        Product product = new Product();
        product.sellerId = sellerId;
        product.strictListing = true;
        product.type = "direct";
        product.name = name;
        product.desc = desc;
        product.shipping = shipping;
        product.image = image;
        product.tags = tags;
        product.status = "selling";
        product.price = price;
        product.quantity = quantity;
        return product;
    }

    public static Product createAuction(
            Long sellerId,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer startPrice,
            Integer bidIncrement,
            Instant endTime,
            Integer restrictedMinutes) {
        Product product = new Product();
        product.sellerId = sellerId;
        product.strictListing = true;
        product.type = "auction";
        product.name = name;
        product.desc = desc;
        product.shipping = shipping;
        product.image = image;
        product.tags = tags;
        product.status = "selling";
        product.startTime = Instant.now();
        product.startPrice = startPrice;
        product.currentPrice = startPrice;
        product.bidIncrement = bidIncrement;
        product.endTime = endTime;
        product.restrictedMinutes = restrictedMinutes;
        product.bidCount = 0;
        product.participantIds = List.of();
        return product;
    }

    public Long getSellerId() { return sellerId; }
    public String getStatus() { return status; }
    public String getId() { return id; }
    public String getType() { return type; }
    public String getName() { return name; }
    public String getDesc() { return desc; }
    public List<String> getShipping() { return shipping; }
    public String getImage() { return image; }

    // 舊商品只有封面，缺少附圖欄位時不必回填。
    public List<String> getAdditionalImages() {
        return additionalImages == null ? List.of() : additionalImages;
    }

    Product withAdditionalImages(List<String> images) {
        if (!images.isEmpty()) additionalImages = images;
        return this;
    }
    public List<String> getTags() { return tags; }
    public Integer getPrice() { return price; }
    public Integer getQuantity() { return quantity; }
    public Integer getStartPrice() { return startPrice; }
    public Integer getBidIncrement() { return bidIncrement; }
    public Instant getEndTime() { return endTime; }
    public Integer getRestrictedMinutes() { return restrictedMinutes; }
    public Integer getCurrentPrice() { return currentPrice; }
    public Long getHighestBidderId() { return highestBidderId; }
    public Integer getBidCount() { return bidCount; }
    public List<Long> getParticipantIds() { return participantIds; }
}
