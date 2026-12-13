package com.NTOUMarketplace.backend.cart;

import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface CartRepository extends MongoRepository<Cart, String> {

    // 根據會員 ID 查詢購物車
    Optional<Cart> findByUserId(Long userId);

    // 檢查會員是否已有購物車
    boolean existsByUserId(Long userId);
}