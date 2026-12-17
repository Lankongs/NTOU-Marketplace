
package com.NTOUMarketplace.backend.order;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class OrderStatusServiceTest {

    private static final String ORDER_ID = "order123";
    private static final Long BUYER_ID = 100L;
    private static final Long SELLER_ID = 200L;

    private MongoTemplate mongoTemplate;
    private OrderStatusService statusService;

    private Order order;

    @BeforeEach
    void setUp() {

        // 使用假的 MongoTemplate
        // 不會連線到真正的 MongoDB
        mongoTemplate = mock(MongoTemplate.class);

        // 使用真正的訂單狀態 Service
        statusService = new OrderStatusService(
                mongoTemplate
        );

        // 建立測試用訂單
        order = mock(Order.class);

        when(order.getShippingCode())
                .thenReturn("meet");
    }

    // 模擬有權限的會員能查到訂單
    private void mockVisibleOrder() {

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(order);
    }

    // 模擬 MongoDB 更新成功
    private void mockSuccessfulUpdate() {

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        )).thenReturn(order);
    }

    // 驗證 MongoDB 更新條件
    private void verifyUpdateConditions(
            String memberField,
            Long memberId,
            String paymentStatus,
            String shipmentStatus) {

        ArgumentCaptor<Query> queryCaptor =
                ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<Update> updateCaptor =
                ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).findAndModify(
                queryCaptor.capture(),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        );

        var query = queryCaptor.getValue()
                .getQueryObject();

        // 必須限制訂單 ID
        assertEquals(
                ORDER_ID,
                query.getString("_id")
        );

        // 必須限制買家或賣家 ID
        assertEquals(
                memberId.longValue(),
                ((Number) query.get(memberField)).longValue()
        );

        // 必須是處理中的訂單
        assertEquals(
                "processing",
                query.getString("status")
        );

        assertEquals(
                paymentStatus,
                query.getString("paymentStatus")
        );

        assertEquals(
                shipmentStatus,
                query.getString("shipmentStatus")
        );

        // 庫存必須已扣除、尚未恢復
        assertEquals(
                Boolean.TRUE,
                query.getBoolean("inventoryAdjusted")
        );

        assertEquals(
                Boolean.FALSE,
                query.getBoolean("inventoryRestored")
        );


        // 驗證取消待回覆期間不能付款、出貨或完成
        var cancelCondition = (org.bson.Document)
                query.get("cancelStatus");

        assertNotNull(cancelCondition);

        assertEquals(
                java.util.Arrays.asList(
                        null,
                        "none",
                        "rejected"
                ),
                cancelCondition.getList("$in", Object.class)
        );

    }

    // ==========================================
    // 測試 1：賣家可以確認收款
    // ==========================================

    @Test
    void sellerShouldConfirmPayment() {

        mockVisibleOrder();
        mockSuccessfulUpdate();

        Order result = statusService.confirmPayment(
                ORDER_ID,
                SELLER_ID
        );

        assertSame(order, result);

        verifyUpdateConditions(
                "sellerId",
                SELLER_ID,
                "pending",
                "pending"
        );

        verify(mongoTemplate).findOne(
                any(Query.class),
                eq(Order.class)
        );
    }

    // ==========================================
    // 測試 2：非賣家不能確認收款
    // ==========================================

    @Test
    void unrelatedMemberCannotConfirmPayment() {

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(null);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.confirmPayment(
                                ORDER_ID,
                                300L
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verify(mongoTemplate, never())
                .findAndModify(
                        any(Query.class),
                        any(Update.class),
                        any(FindAndModifyOptions.class),
                        eq(Order.class)
                );
    }

    // ==========================================
    // 測試 3：賣家可以確認面交交付
    // ==========================================

    @Test
    void sellerShouldShipMeetupOrder() {

        mockVisibleOrder();
        mockSuccessfulUpdate();

        Order result = statusService.shipOrder(
                ORDER_ID,
                SELLER_ID,
                null
        );

        assertSame(order, result);

        verifyUpdateConditions(
                "sellerId",
                SELLER_ID,
                "paid",
                "pending"
        );

        // 面交不需要物流追蹤碼
        ArgumentCaptor<Update> updateCaptor =
                ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        );

        var updates = updateCaptor.getValue()
        .getUpdateObject();

        var setFields = (org.bson.Document) updates.get("$set");

        assertNotNull(setFields);

        assertEquals(
                "shipped",
                setFields.getString("shipmentStatus")
        );
        assertEquals("completed",setFields.getString("status"));
        assertEquals(setFields.get("shippedAt"),setFields.get("completedAt"));
        assertFalse(setFields.containsKey("autoCompleteAt"));

        assertNotNull(
                setFields.get("shippedAt")
        );

        assertFalse(
                setFields.containsKey("tracingNumber")
        );
    }

    // ==========================================
    // 測試 4：一般物流必須提供追蹤碼
    // ==========================================

    @Test
    void deliveryOrderRequiresTrackingNumber() {

        when(order.getShippingCode())
                .thenReturn("delivery");

        mockVisibleOrder();

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.shipOrder(
                                ORDER_ID,
                                SELLER_ID,
                                "   "
                        )
                );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        verify(mongoTemplate, never())
                .findAndModify(
                        any(Query.class),
                        any(Update.class),
                        any(FindAndModifyOptions.class),
                        eq(Order.class)
                );
    }

    // ==========================================
    // 測試 5：一般物流有追蹤碼才能出貨
    // ==========================================

    @Test
    void sellerShouldShipDeliveryOrder() {

        when(order.getShippingCode())
                .thenReturn("delivery");

        mockVisibleOrder();
        mockSuccessfulUpdate();

        Order result = statusService.shipOrder(
                ORDER_ID,
                SELLER_ID,
                "TRACK123456"
        );

        assertSame(order, result);

        verifyUpdateConditions(
                "sellerId",
                SELLER_ID,
                "paid",
                "pending"
        );

        ArgumentCaptor<Update> updateCaptor =
                ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        );

        var updates = updateCaptor.getValue()
        .getUpdateObject();

        var setFields = (org.bson.Document) updates.get("$set");

        assertNotNull(setFields);

        assertEquals(
                "shipped",
                setFields.getString("shipmentStatus")
        );
        assertFalse(setFields.containsKey("status"));
        assertFalse(setFields.containsKey("completedAt"));

        assertEquals(
                "TRACK123456",
                setFields.getString("tracingNumber")
        );

        assertNotNull(
                setFields.get("shippedAt")
        );
    }

    // ==========================================
    // 測試 6：非賣家不能確認出貨
    // ==========================================

    @Test
    void unrelatedMemberCannotShipOrder() {

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(null);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.shipOrder(
                                ORDER_ID,
                                300L,
                                null
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verify(mongoTemplate, never())
                .findAndModify(
                        any(Query.class),
                        any(Update.class),
                        any(FindAndModifyOptions.class),
                        eq(Order.class)
                );
    }

    // ==========================================
    // 測試 7：買家可以確認完成交易
    // ==========================================

    @Test
    void buyerShouldCompleteOrder() {

        mockVisibleOrder();
        mockSuccessfulUpdate();

        Order result = statusService.completeOrder(
                ORDER_ID,
                BUYER_ID
        );

        assertSame(order, result);

        verifyUpdateConditions(
                "buyerId",
                BUYER_ID,
                "paid",
                "shipped"
        );
    }

    // ==========================================
    // 測試 8：非買家不能完成交易
    // ==========================================

    @Test
    void unrelatedMemberCannotCompleteOrder() {

        when(mongoTemplate.findOne(
                any(Query.class),
                eq(Order.class)
        )).thenReturn(null);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.completeOrder(
                                ORDER_ID,
                                300L
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verify(mongoTemplate, never())
                .findAndModify(
                        any(Query.class),
                        any(Update.class),
                        any(FindAndModifyOptions.class),
                        eq(Order.class)
                );
    }

    // ==========================================
    // 測試 9：訂單狀態不符時不可重複更新
    // ==========================================

    @Test
    void shouldRejectInvalidStatusTransition() {

        mockVisibleOrder();

        // 模擬 MongoDB 更新條件不符合
        // 例如這筆訂單已經收過款
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        )).thenReturn(null);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.confirmPayment(
                                ORDER_ID,
                                SELLER_ID
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );
    }

    // ==========================================
    // 測試 10：訂單 ID 不可為空
    // ==========================================

    @Test
    void shouldRejectBlankOrderId() {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.confirmPayment(
                                "   ",
                                SELLER_ID
                        )
                );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        verifyNoInteractions(mongoTemplate);
    }


    // ==========================================
    // 測試：已出貨訂單不可再次確認出貨
    // ==========================================

    @Test
    void shouldRejectRepeatedShipment() {

        mockVisibleOrder();

        // 模擬訂單狀態已不符合更新條件
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        )).thenReturn(null);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.shipOrder(
                                ORDER_ID,
                                SELLER_ID,
                                null
                        )
                );

        // 重複出貨應回傳 409 Conflict
        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        // 必須限制只有尚未出貨的訂單才能更新
        verifyUpdateConditions(
                "sellerId",
                SELLER_ID,
                "paid",
                "pending"
        );
    }


    // ==========================================
    // 測試：已完成訂單不可再次完成
    // ==========================================

    @Test
    void shouldRejectRepeatedCompletion() {

        mockVisibleOrder();

        // 模擬 MongoDB 找不到符合狀態條件的訂單
        // 例如訂單已完成，不能再次更新
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Order.class)
        )).thenReturn(null);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.completeOrder(
                                ORDER_ID,
                                BUYER_ID
                        )
                );

        // 不合法的狀態轉換應回傳 409 Conflict
        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );
    }


}
