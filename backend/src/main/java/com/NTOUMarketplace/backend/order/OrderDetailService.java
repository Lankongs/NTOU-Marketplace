
package com.NTOUMarketplace.backend.order;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderDetailService {

    private final OrderRepository orderRepository;

    public OrderDetailService(
            OrderRepository orderRepository) {

        this.orderRepository = orderRepository;
    }

    // 查詢登入會員有權查看的指定訂單
    public Order getOrderDetail(
            String orderId,
            Long memberId) {

        // 檢查訂單 ID 是否有效
        if (orderId == null || orderId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單 ID 不可為空");
        }

        // 限制只有買家或賣家能取得訂單
        return orderRepository
                .findVisibleOrderById(orderId, memberId)
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "找不到訂單"));
    }
}
