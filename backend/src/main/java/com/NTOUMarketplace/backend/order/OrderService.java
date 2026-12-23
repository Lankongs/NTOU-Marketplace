
package com.NTOUMarketplace.backend.order;

import java.util.List;

import org.springframework.stereotype.Service;

@Service
public class OrderService {

    private final OrderRepository orderRepository;

    // 建構子：由 Spring Boot 提供 OrderRepository
    public OrderService(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    // 查詢指定買家的所有訂單
    public List<Order> getBuyerOrders(Long buyerId) {
        return orderRepository
                .findByBuyerIdOrderByCreatedAtDesc(buyerId);
    }

    // 查詢指定賣家的所有訂單
    public List<Order> getSellerOrders(Long sellerId) {
        return orderRepository
                .findBySellerIdOrderByCreatedAtDesc(sellerId);
    }

    // 依訂單狀態查詢買家訂單
    public List<Order> getBuyerOrdersByStatus(
            Long buyerId, String status) {

        return orderRepository
                .findByBuyerIdAndStatusOrderByCreatedAtDesc(
                        buyerId, status);
    }

    // 依訂單狀態查詢賣家訂單
    public List<Order> getSellerOrdersByStatus(
            Long sellerId, String status) {

        return orderRepository
                .findBySellerIdAndStatusOrderByCreatedAtDesc(
                        sellerId, status);
    }
}
