
package com.NTOUMarketplace.backend.order;

import java.util.List;

import org.bson.Document;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class OrderNotificationScheduledWorkerTest {

    private MongoTemplate mongoTemplate;
    private OrderNotificationDispatcher dispatcher;
    private OrderNotificationScheduledWorker worker;

    @BeforeEach
    void setUp() {

        // 使用假的 MongoTemplate
        // 不連線到任何資料庫
        mongoTemplate = mock(MongoTemplate.class);

        // 使用假的 Dispatcher
        // 不會真正建立通知
        dispatcher = mock(OrderNotificationDispatcher.class);

        // 測試真正的 Worker
        worker = new OrderNotificationScheduledWorker(
                mongoTemplate,
                dispatcher
        );
    }

    // ==========================================
    // 共用方法：建立測試通知事件
    // ==========================================

    private OrderNotificationOutbox mockEvent(
            String orderId) {

        OrderNotificationOutbox event =
                mock(OrderNotificationOutbox.class);

        when(event.getOrderId())
                .thenReturn(orderId);

        return event;
    }

    // ==========================================
    // 共用方法：模擬 MongoDB 查詢結果
    // ==========================================

    private void mockEvents(
            List<OrderNotificationOutbox> events) {

        when(mongoTemplate.find(
                any(Query.class),
                eq(OrderNotificationOutbox.class)
        )).thenReturn(events);
    }

    // ==========================================
    // 測試 1：正確呼叫 Dispatcher 派送通知
    // ==========================================

    @Test
    void shouldDispatchPendingNotifications() {

        OrderNotificationOutbox first =
                mockEvent("order001");

        OrderNotificationOutbox second =
                mockEvent("order002");

        mockEvents(List.of(first, second));

        when(dispatcher.dispatchOne("order001"))
                .thenReturn(true);

        when(dispatcher.dispatchOne("order002"))
                .thenReturn(true);

        worker.dispatchPendingNotifications();

        verify(dispatcher, times(1))
                .dispatchOne("order001");

        verify(dispatcher, times(1))
                .dispatchOne("order002");

        verifyNoMoreInteractions(dispatcher);
    }

    // ==========================================
    // 測試 2：單次查詢最多 20 筆
    // ==========================================

    @Test
    void shouldLimitBatchSizeToTwenty() {

        mockEvents(List.of());

        worker.dispatchPendingNotifications();

        ArgumentCaptor<Query> queryCaptor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                queryCaptor.capture(),
                eq(OrderNotificationOutbox.class)
        );

        Query query = queryCaptor.getValue();

        // 每次最多讀取 20 筆
        assertEquals(20, query.getLimit());

        // 優先處理較早建立的事件
        Document sort = query.getSortObject();

        assertEquals(
                1,
                ((Number) sort.get("createdAt")).intValue()
        );
    }

    // ==========================================
    // 測試 3：查詢條件必須包含安全限制
    // ==========================================

    @Test
    void shouldQueryPendingAndExpiredEvents() {

        mockEvents(List.of());

        worker.dispatchPendingNotifications();

        ArgumentCaptor<Query> queryCaptor =
                ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                queryCaptor.capture(),
                eq(OrderNotificationOutbox.class)
        );

        Document query =
                queryCaptor.getValue().getQueryObject();

        // 最外層包含兩種可處理的事件：
        // 1. pending 且已達重試時間
        // 2. processing 但租約已逾期
        List<Document> branches =
                query.getList("$or", Document.class);

        assertNotNull(branches);
        assertEquals(2, branches.size());

        Document pendingBranch = branches.get(0);
        Document expiredBranch = branches.get(1);

        List<Document> pendingConditions =
                pendingBranch.getList(
                        "$and",
                        Document.class
                );

        assertNotNull(pendingConditions);

        // pending 分支必須有狀態、
        // 嘗試次數以及重試時間條件
        assertTrue(
                pendingConditions.stream()
                        .anyMatch(condition ->
                                "pending".equals(
                                        condition.getString("status")
                                )
                        )
        );

        assertTrue(
                pendingConditions.stream()
                        .anyMatch(condition ->
                                condition.containsKey("attempts")
                        )
        );

        assertTrue(
                pendingConditions.stream()
                        .anyMatch(condition ->
                                condition.containsKey("$or")
                        )
        );

        // processing 分支必須有租約逾期條件
        List<Document> expiredConditions =
                expiredBranch.getList(
                        "$and",
                        Document.class
                );

        assertNotNull(expiredConditions);

        assertTrue(
                expiredConditions.stream()
                        .anyMatch(condition ->
                                "processing".equals(
                                        condition.getString("status")
                                )
                        )
        );

        assertTrue(
                expiredConditions.stream()
                        .anyMatch(condition ->
                                condition.containsKey("leaseUntil")
                        )
        );
    }

    // ==========================================
    // 測試 4：單筆通知失敗不影響下一筆
    // ==========================================

    @Test
    void shouldContinueAfterOneDispatchFails() {

        OrderNotificationOutbox first =
                mockEvent("order001");

        OrderNotificationOutbox second =
                mockEvent("order002");

        mockEvents(List.of(first, second));

        // 模擬第一筆派送發生錯誤
        when(dispatcher.dispatchOne("order001"))
                .thenThrow(
                        new RuntimeException(
                                "模擬通知派送失敗"
                        )
                );

        when(dispatcher.dispatchOne("order002"))
                .thenReturn(true);

        // Worker 應處理例外，繼續下一筆
        assertDoesNotThrow(
                () -> worker.dispatchPendingNotifications()
        );

        verify(dispatcher).dispatchOne("order001");
        verify(dispatcher).dispatchOne("order002");
    }

    // ==========================================
    // 測試 5：沒有通知就不派送
    // ==========================================

    @Test
    void shouldDoNothingWhenNoEventsExist() {

        mockEvents(List.of());

        worker.dispatchPendingNotifications();

        verifyNoInteractions(dispatcher);
    }

    // ==========================================
    // 測試 6：缺少訂單 ID 時安全略過
    // ==========================================

    @Test
    void shouldSkipEventWithoutOrderId() {

        OrderNotificationOutbox invalid =
                mockEvent("   ");

        OrderNotificationOutbox valid =
                mockEvent("order002");

        mockEvents(List.of(invalid, valid));

        when(dispatcher.dispatchOne("order002"))
                .thenReturn(true);

        worker.dispatchPendingNotifications();

        // 不可以呼叫空白訂單 ID
        verify(dispatcher, never())
                .dispatchOne("   ");

        // 正常通知仍要處理
        verify(dispatcher).dispatchOne("order002");

        verifyNoMoreInteractions(dispatcher);
    }

    // ==========================================
    // 測試 7：資料庫查詢失敗時安全結束
    // ==========================================

    @Test
    void shouldHandleMongoQueryFailure() {

        when(mongoTemplate.find(
                any(Query.class),
                eq(OrderNotificationOutbox.class)
        )).thenThrow(
                new RuntimeException(
                        "模擬 MongoDB 查詢失敗"
                )
        );

        // Worker 會記錄錯誤，不中斷排程執行
        assertDoesNotThrow(
                () -> worker.dispatchPendingNotifications()
        );

        verifyNoInteractions(dispatcher);
    }
}
