package com.NTOUMarketplace.backend.cart;

// 購物車中的單筆商品
public class CartItem {

    // 商品 ID，對應 Product.java 的 id
    private String productId;

    // 商品規格，目前預設為 default
    private String variant;

    // 購買數量
    private Integer quantity;

    // MongoDB 讀取資料時使用
    public CartItem() {
    }

    // 建立購物車商品項目
    public CartItem(
            String productId,
            String variant,
            Integer quantity) {

        this.productId = productId;
        this.variant = variant;
        this.quantity = quantity;
    }

    // 取得商品資訊
    public String getProductId() {
        return productId;
    }

    public String getVariant() {
        return variant;
    }

    public Integer getQuantity() {
        return quantity;
    }

    // 修改購買數量
    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }
}