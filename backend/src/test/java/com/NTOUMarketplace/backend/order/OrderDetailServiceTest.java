
package com.NTOUMarketplace.backend.order;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class OrderDetailServiceTest {

    private OrderRepository orderRepository;
    private OrderDetailService detailService;

    @BeforeEach
    void setUp() {

        // 使用假的 Repository，不連接 MongoDB
        orderRepository = mock(OrderRepository.class);

        // 使用真正的訂單詳情 Service
        detailService = new OrderDetailService(
                orderRepository
        );
    }

    // 測試 1：買家可以查看自己的訂單
    @Test
    void shouldAllowBuyerToViewOrder() {

        Order order = mock(Order.class);

        when(orderRepository.findVisibleOrderById(
                "order123", 100L
        )).thenReturn(Optional.of(order));

        Order result = detailService.getOrderDetail(
                "order123", 100L
        );

        assertSame(order, result);

        verify(orderRepository).findVisibleOrderById(
                "order123", 100L
        );
    }

    // 測試 2：賣家可以查看自己的訂單
    @Test
    void shouldAllowSellerToViewOrder() {

        Order order = mock(Order.class);

        when(orderRepository.findVisibleOrderById(
                "order123", 200L
        )).thenReturn(Optional.of(order));

        Order result = detailService.getOrderDetail(
                "order123", 200L
        );

        assertSame(order, result);

        verify(orderRepository).findVisibleOrderById(
                "order123", 200L
        );
    }

    // 測試 3：其他會員不能查看訂單
    @Test
    void shouldRejectUnrelatedMember() {

        when(orderRepository.findVisibleOrderById(
                "order123", 300L
        )).thenReturn(Optional.empty());

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> detailService.getOrderDetail(
                                "order123", 300L
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );
    }

    // 測試 4：訂單不存在時回傳 404
    @Test
    void shouldRejectNonexistentOrder() {

        when(orderRepository.findVisibleOrderById(
                "nonexistent", 100L
        )).thenReturn(Optional.empty());

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> detailService.getOrderDetail(
                                "nonexistent", 100L
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );
    }

    // 測試 5：訂單 ID 不可以是空白
    @Test
    void shouldRejectBlankOrderId() {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> detailService.getOrderDetail(
                                "   ", 100L
                        )
                );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        // ID 無效時，不應查詢資料庫
        verifyNoInteractions(orderRepository);
    }
}
