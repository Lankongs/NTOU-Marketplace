
package com.NTOUMarketplace.backend.order;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface OrderRepository
        extends MongoRepository<Order, String> {

    // 查詢某位買家的所有訂單，最新訂單排最前面
    List<Order> findByBuyerIdOrderByCreatedAtDesc(Long buyerId);

    // 查詢某位賣家的所有訂單，最新訂單排最前面
    List<Order> findBySellerIdOrderByCreatedAtDesc(Long sellerId);

    // 查詢某位買家指定狀態的訂單
    List<Order> findByBuyerIdAndStatusOrderByCreatedAtDesc(
            Long buyerId, String status);

    // 查詢某位賣家指定狀態的訂單
    List<Order> findBySellerIdAndStatusOrderByCreatedAtDesc(
            Long sellerId, String status);
}
