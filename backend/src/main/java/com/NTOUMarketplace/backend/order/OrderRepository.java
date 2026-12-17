
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

public interface OrderRepository
        extends MongoRepository<Order, String> {

    // 批次補齊歷史通知，只讀取登入會員參與的訂單及摘要所需欄位。
    @Query(value = "{ '_id': { '$in': ?0 }, '$or': [{ 'buyerId': ?1 }, { 'sellerId': ?1 }] }",
            fields = "{ '_id': 1, 'items.name': 1, 'items.quantity': 1 }")
    List<Order> findVisibleSummaries(List<String> ids, Long memberId);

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

    
    // 查詢指定訂單，但只有買家或賣家本人能取得
    @Query("""
            {
              '_id': ?0,
              '$or': [
                { 'buyerId': ?1 },
                { 'sellerId': ?1 }
              ]
            }
            """)
    Optional<Order> findVisibleOrderById(
            String orderId,
            Long memberId
    );

}
