
package com.NTOUMarketplace.backend.order;

public class OrderItem {

    // 商品 ID，對應 Product.java 的 id
    private String productId;

    // 下單當時的商品規格
    private String variant;
    private boolean auction;
    public boolean isAuction() { return auction; }
    void markAuction() { auction = true; }

    // 下單當時的商品名稱與圖片
    private String name;
    private String image;

    // 下單當時的單價與購買數量
    private Integer unitPrice;
    private Integer quantity;

    // 供 MongoDB 讀取資料使用
    public OrderItem() {
    }

    // 建立訂單商品項目
    public OrderItem(
            String productId,
            String variant,
            String name,
            String image,
            Integer unitPrice,
            Integer quantity) {

        this.productId = productId;
        this.variant = variant;
        this.name = name;
        this.image = image;
        this.unitPrice = unitPrice;
        this.quantity = quantity;
    }

    // 取得商品資料
    public String getProductId() { return productId; }
    public String getVariant() { return variant; }
    public String getName() { return name; }
    public String getImage() { return image; }
    public Integer getUnitPrice() { return unitPrice; }
    public Integer getQuantity() { return quantity; }
}
