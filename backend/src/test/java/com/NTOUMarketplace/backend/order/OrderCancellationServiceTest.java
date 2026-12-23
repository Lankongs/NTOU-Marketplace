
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


    // 模擬買家已提出取消申請，正在等待賣家回覆
    private void mockPendingCancelByBuyer() {

        when(order.getBuyerId())
                .thenReturn(BUYER_ID);

        when(order.getRequestedBy())
                .thenReturn(BUYER_ID);

        when(order.getCancelStatus())
                .thenReturn("pending");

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
    }
    
    // 測試 1：提出取消申請時，只記錄申請，不恢復庫存
    @Test
    void shouldRequestCancellationWithoutRestoringInventory() {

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

        Order result = cancellationService.cancelOrder(
                ORDER_ID,
                BUYER_ID,
                "不需要了"
        );

        assertSame(order, result);

        // 檢查實際送給 MongoDB 的更新內容
        var updateCaptor =
                org.mockito.ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        );

        var setFields = (org.bson.Document)
                updateCaptor.getValue()
                        .getUpdateObject()
                        .get("$set");

        assertEquals("pending",
                setFields.getString("cancelStatus"));

        assertEquals(BUYER_ID,
                setFields.get("requestedBy"));

        assertNotNull(
                setFields.get("cancelRequestedAt"));

        // 申請階段不應直接取消訂單
        assertFalse(setFields.containsKey("status"));

        // 申請階段不應恢復商品庫存
        verify(mongoTemplate, never()).updateFirst(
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

    
    // 測試 6：同意取消後，若恢復庫存失敗，必須拋出錯誤
    @Test
    void shouldRejectWhenInventoryRestoreFails() {

        mockPendingCancelByBuyer();

        // 模擬商品庫存更新失敗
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
                        () -> cancellationService.respondCancellation(
                                ORDER_ID,
                                SELLER_ID,
                                "approve"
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


    // 測試 8：賣家同意取消，必須恢復庫存
    @Test
    void shouldApproveCancellationAndRestoreInventory() {

        mockPendingCancelByBuyer();

        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Product.class)
        )).thenReturn(
                UpdateResult.acknowledged(1L, 1L, null)
        );

        Order result = cancellationService.respondCancellation(
                ORDER_ID,
                SELLER_ID,
                "approve"
        );

        assertSame(order, result);

        var updateCaptor =
                org.mockito.ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        );

        var fields = (org.bson.Document)
                updateCaptor.getValue()
                        .getUpdateObject().get("$set");

        assertEquals("approved",
                fields.getString("cancelStatus"));
        assertEquals("cancelled",
                fields.getString("status"));
        assertEquals(true,
                fields.getBoolean("inventoryRestored"));

        var productQueryCaptor =
                org.mockito.ArgumentCaptor.forClass(Query.class);
        var productUpdateCaptor =
                org.mockito.ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate, times(2)).updateFirst(
                productQueryCaptor.capture(),
                productUpdateCaptor.capture(),
                eq(Product.class)
        );

        var firstInc = (org.bson.Document)
                productUpdateCaptor.getAllValues()
                        .get(0)
                        .getUpdateObject()
                        .get("$inc");
        assertNotNull(firstInc);
        assertEquals(2, firstInc.get("quantity"));

        var secondQuery = productQueryCaptor.getAllValues().get(1).getQueryObject();
        assertEquals("sold", secondQuery.getString("status"));

        var secondSet = (org.bson.Document)
                productUpdateCaptor.getAllValues()
                        .get(1)
                        .getUpdateObject()
                        .get("$set");
        assertNotNull(secondSet);
        assertEquals("selling", secondSet.getString("status"));
    }

    // 測試 9：賣家拒絕取消，交易繼續且庫存不變
    @Test
    void shouldRejectCancellationWithoutRestoringInventory() {

        mockPendingCancelByBuyer();

        Order result = cancellationService.respondCancellation(
                ORDER_ID,
                SELLER_ID,
                "reject"
        );

        assertSame(order, result);

        var updateCaptor =
                org.mockito.ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        );

        var fields = (org.bson.Document)
                updateCaptor.getValue()
                        .getUpdateObject().get("$set");

        assertEquals("rejected",
                fields.getString("cancelStatus"));

        // 拒絕取消時，不應更改訂單主狀態
        assertFalse(fields.containsKey("status"));
        assertFalse(fields.containsKey("inventoryRestored"));

        verify(mongoTemplate, never()).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Product.class)
        );
    }

    // 測試 10：申請被拒絕後，不得再次申請取消
    @Test
    void shouldNotRequestCancellationAgainAfterRejection() {

        when(order.getCancelStatus())
                .thenReturn("rejected");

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
                                "再次申請"
                        )
                );

        assertEquals(HttpStatus.CONFLICT,
                exception.getStatusCode());

        verify(mongoTemplate, never()).findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        );
    }

}
