package com.NTOUMarketplace.backend.cart;

import java.util.ArrayList;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// MongoDB 中的一筆購物車
@Document(collection = "carts")
public class Cart {

    @Id
    private String id;

    // 購物車所屬會員 ID
    private Long userId;

    // 購物車中的商品
    private List<CartItem> items = new ArrayList<>();

    // MongoDB 讀取資料時使用
    public Cart() {
    }

    // 建立一位會員的購物車
    public Cart(Long userId) {
        this.userId = userId;
        this.items = new ArrayList<>();
    }

    // 取得購物車資料
    public String getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public List<CartItem> getItems() {
        return items;
    }

    // 更新購物車商品清單
    public void setItems(List<CartItem> items) {
        this.items = items;
    }
}