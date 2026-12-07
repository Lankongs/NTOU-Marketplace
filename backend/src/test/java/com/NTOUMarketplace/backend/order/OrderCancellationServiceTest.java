
package com.NTOUMarketplace.backend.order;

import java.util.List;

import com.NTOUMarketplace.backend.product.Product;
import com.mongodb.client.result.UpdateResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class OrderCancellationServiceTest {

    private static final String ORDER_ID = "order123";
    private static final String PRODUCT_ID = "product001";

    private static final Long BUYER_ID = 100L;
    private static final Long SELLER_ID = 200L;

    private MongoTemplate mongoTemplate;
    private OrderCancellationService cancellationService;

    private Order order;
    private OrderItem item;

    @BeforeEach
    void setUp() {

        // 使用假的 MongoTemplate
        // 不會連接真正的資料庫
        mongoTemplate = mock(MongoTemplate.class);

        cancellationService =
                new OrderCancellationService(mongoTemplate);

        // 模擬訂單中的商品
        item = mock(OrderItem.class);

        when(item.getProductId())
                .thenReturn(PRODUCT_ID);

        when(item.getQuantity())
                .thenReturn(2);

        // 模擬一張可以取消的訂單
        order = mock(Order.class);

        when(order.getStatus())
                .thenReturn("processing");

        when(order.getPaymentStatus())
                .thenReturn("pending");

        when(order.getShipmentStatus())
                .thenReturn("pending");

        when(order.isInventoryAdjusted())
                .thenReturn(true);

        when(order.isInventoryRestored())
                .thenReturn(false);

        when(order.getSellerId())
                .thenReturn(SELLER_ID);

        when(order.getItems())
                .thenReturn(List.of(item));
    }

    // ==========================================
    // 測試 1：正常取消訂單並執行庫存恢復
    // ==========================================

    @Test
    void shouldCancelOrderAndRestoreInventory() {

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(order);

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        )).thenReturn(order);

        // 模擬成功更新一筆商品
        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Product.class)
        )).thenReturn(
                UpdateResult.acknowledged(1L, 1L, null)
        );

        Order result = cancellationService.cancelOrder(
                ORDER_ID,
                BUYER_ID,
                "不需要了"
        );

        assertSame(order, result);

        // 確認訂單狀態更新只執行一次
        verify(mongoTemplate, times(1))
                .findAndModify(
                        any(Query.class),
                        any(Update.class),
                        any(FindAndModifyOptions.class),
                        eq(Order.class)
                );

        // 確認庫存恢復只執行一次
        verify(mongoTemplate, times(1))
                .updateFirst(
                        any(Query.class),
                        any(Update.class),
                        eq(Product.class)
                );
    }

    // ==========================================
    // 測試 2：不是買家本人，不能取消
    // ==========================================

    @Test
    void shouldRejectUnrelatedMember() {

        // 模擬查不到這位會員有權取消的訂單
        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(null);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> cancellationService.cancelOrder(
                                ORDER_ID,
                                300L,
                                "想取消"
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verify(mongoTemplate, never())
                .updateFirst(
                        any(Query.class),
                        any(Update.class),
                        eq(Product.class)
                );
    }

    // ==========================================
    // 測試 3：已取消的訂單不能再次取消
    // ==========================================

    @Test
    void shouldRejectAlreadyCancelledOrder() {

        when(order.getStatus())
                .thenReturn("cancelled");

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(order);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> cancellationService.cancelOrder(
                                ORDER_ID,
                                BUYER_ID,
                                "再次取消"
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        // 不可以再次恢復商品庫存
        verify(mongoTemplate, never())
                .updateFirst(
                        any(Query.class),
                        any(Update.class),
                        eq(Product.class)
                );
    }

    // ==========================================
    // 測試 4：已付款的訂單不能直接取消
    // ==========================================

    @Test
    void shouldRejectPaidOrder() {

        when(order.getPaymentStatus())
                .thenReturn("paid");

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(order);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> cancellationService.cancelOrder(
                                ORDER_ID,
                                BUYER_ID,
                                "想取消"
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        verify(mongoTemplate, never())
                .updateFirst(
                        any(Query.class),
                        any(Update.class),
                        eq(Product.class)
                );
    }

    // ==========================================
    // 測試 5：已出貨的訂單不能直接取消
    // ==========================================

    @Test
    void shouldRejectShippedOrder() {

        when(order.getShipmentStatus())
                .thenReturn("shipped");

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(order);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> cancellationService.cancelOrder(
                                ORDER_ID,
                                BUYER_ID,
                                "想取消"
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        verify(mongoTemplate, never())
                .updateFirst(
                        any(Query.class),
                        any(Update.class),
                        eq(Product.class)
                );
    }

    // ==========================================
    // 測試 6：商品庫存恢復失敗，應拋出錯誤
    // ==========================================

    @Test
    void shouldRejectWhenInventoryRestoreFails() {

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(order);

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        )).thenReturn(order);

        // 模擬沒有任何商品成功更新
        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Product.class)
        )).thenReturn(
                UpdateResult.acknowledged(0L, 0L, null)
        );

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> cancellationService.cancelOrder(
                                ORDER_ID,
                                BUYER_ID,
                                "不需要了"
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );
    }

    // ==========================================
    // 測試 7：取消原因不能是空白
    // ==========================================

    @Test
    void shouldRejectBlankCancellationReason() {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> cancellationService.cancelOrder(
                                ORDER_ID,
                                BUYER_ID,
                                "   "
                        )
                );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        // 原因不合法，不應進行任何資料庫操作
        verifyNoInteractions(mongoTemplate);
    }
}
