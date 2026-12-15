
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;

import com.NTOUMarketplace.backend.product.Product;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

public class OrderCreationServiceTest {

    private OrderCheckoutPreparationService preparationService;
    private OrderInventoryService inventoryService;
    private OrderRepository orderRepository;
    private OrderSubmissionService submissionService;
    private OrderSubmissionRepository submissionRepository;
    private OrderNotificationOutboxRepository outboxRepository;

    private OrderCreationService creationService;

    private static final String REQUEST_KEY =
            "8f84d60c-e540-4a9e-a8be-4719112c863d";

    // 每次測試前建立假的 Service 和 Repository
    @BeforeEach
    void setUp() {

        preparationService =
                mock(OrderCheckoutPreparationService.class);

        inventoryService =
                mock(OrderInventoryService.class);

        orderRepository = mock(OrderRepository.class);

        submissionService = mock(OrderSubmissionService.class);

        submissionRepository =
                mock(OrderSubmissionRepository.class);

        outboxRepository =
                mock(OrderNotificationOutboxRepository.class);

        creationService = new OrderCreationService(
                preparationService,
                inventoryService,
                orderRepository,
                submissionService,
                submissionRepository,
                outboxRepository,
                org.mockito.Mockito.mock(
                        com.NTOUMarketplace.backend.cart.CartOrderSyncService.class
                )
        );

        // 模擬提交紀錄建立成功
        when(submissionService.reserve(10L, REQUEST_KEY))
                .thenAnswer(invocation ->
                        OrderSubmission.create(10L, REQUEST_KEY));

        // 模擬提交紀錄更新成功
        when(submissionRepository.save(any(OrderSubmission.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        // 模擬待通知事件儲存成功
        when(outboxRepository.insert(any(OrderNotificationOutbox.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    // 建立一個賣家的結帳請求
    private CreateOrderRequest createRequest() {

        CreateOrderRequest.Group group =
                new CreateOrderRequest.Group(
                        List.of(
                                new CreateOrderRequest.Item(
                                        "book001", 2)
                        ),
                        "meet",
                        Map.of(
                                "meetingPlace", "海大圖書館",
                                "meetingTime", "2026-12-10 15:00"
                        )
                );

        return new CreateOrderRequest(List.of(group));
    }

    // 建立測試商品
    private Product createProduct(int price) {

        return Product.createDirect(
                20L,
                "二手課本",
                "測試商品",
                List.of("meet"),
                "",
                List.of("二手"),
                price,
                3
        );
    }

    // 模擬結帳資料已通過驗證
    private void mockPreparation() {

        var preparedItem =
                new OrderCheckoutPreparationService.PreparedItem(
                        "book001",
                        "二手課本",
                        300,
                        2
                );

        var preparedOrder =
                new OrderCheckoutPreparationService.PreparedOrder(
                        20L,
                        "meet",
                        0,
                        600,
                        600,
                        List.of(preparedItem)
                );

        when(preparationService.prepare(
                any(CreateOrderRequest.class),
                eq(10L)
        )).thenReturn(List.of(preparedOrder));
    }

    // 模擬 MongoDB 儲存訂單後，指派訂單 ID
    private void mockOrderSave() {

        when(orderRepository.save(any(Order.class)))
                .thenAnswer(invocation -> {

                    // 使用假的 Order 模擬資料庫回傳
                    Order savedOrder = mock(Order.class);

                    when(savedOrder.getId())
                            .thenReturn("order001");

                    return savedOrder;
                });
    }

    // 測試 1：正常下單、儲存通知事件與提交紀錄
    @Test
    void shouldCreateOrderSuccessfully() {

        mockPreparation();
        mockOrderSave();

        when(inventoryService.decreaseStock("book001", 2))
                .thenReturn(createProduct(300));

        List<Order> result = creationService.createOrders(
                createRequest(),
                10L,
                "測試買家",
                REQUEST_KEY
        );

        assertEquals(1, result.size());
        assertEquals("order001", result.get(0).getId());

        // 確認真正送入 Repository 的訂單內容
        ArgumentCaptor<Order> orderCaptor =
                ArgumentCaptor.forClass(Order.class);

        verify(orderRepository).save(orderCaptor.capture());

        Order order = orderCaptor.getValue();

        assertEquals(10L, order.getBuyerId());
        assertEquals(20L, order.getSellerId());
        assertEquals(600, order.getTotalAmount());
        assertTrue(order.isInventoryAdjusted());

        // 確認通知事件已被儲存一次
        verify(outboxRepository, times(1))
                .insert(any(OrderNotificationOutbox.class));

        // 確認提交紀錄已完成
        verify(submissionRepository).save(argThat(submission ->
                "completed".equals(submission.getStatus())
                && submission.getOrderIds().equals(
                        List.of("order001"))
        ));

        // 確認重要操作的先後順序
        var executionOrder = inOrder(
                submissionService,
                preparationService,
                inventoryService,
                orderRepository,
                outboxRepository,
                submissionRepository
        );

        executionOrder.verify(submissionService)
                .reserve(10L, REQUEST_KEY);

        executionOrder.verify(preparationService)
                .prepare(any(CreateOrderRequest.class), eq(10L));

        executionOrder.verify(inventoryService)
                .decreaseStock("book001", 2);

        executionOrder.verify(orderRepository)
                .save(any(Order.class));

        executionOrder.verify(outboxRepository)
                .insert(any(OrderNotificationOutbox.class));

        executionOrder.verify(submissionRepository)
                .save(any(OrderSubmission.class));
    }

    // 測試 2：庫存不足時不能建立訂單或通知事件
    @Test
    void insufficientStockShouldNotSaveOrder() {

        mockPreparation();

        when(inventoryService.decreaseStock("book001", 2))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "商品庫存不足"
                ));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> creationService.createOrders(
                        createRequest(), 10L,
                        "測試買家", REQUEST_KEY
                )
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        verifyNoInteractions(
                orderRepository,
                outboxRepository,
                submissionRepository
        );
    }

    // 測試 3：商品價格改變時不能建立通知事件
    @Test
    void changedPriceShouldNotSaveOrder() {

        mockPreparation();

        when(inventoryService.decreaseStock("book001", 2))
                .thenReturn(createProduct(350));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> creationService.createOrders(
                        createRequest(), 10L,
                        "測試買家", REQUEST_KEY
                )
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        verifyNoInteractions(
                orderRepository,
                outboxRepository,
                submissionRepository
        );
    }

    // 測試 4：重複提交時不能建立訂單或通知事件
    @Test
    void duplicateSubmissionShouldNotDecreaseStock() {

        when(submissionService.reserve(10L, REQUEST_KEY))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "此筆結帳請求已提交"
                ));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> creationService.createOrders(
                        createRequest(), 10L,
                        "測試買家", REQUEST_KEY
                )
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        verifyNoInteractions(
                preparationService,
                inventoryService,
                orderRepository,
                outboxRepository,
                submissionRepository
        );
    }

    // 測試 5：訂單沒有 ID 時不能建立通知事件
    @Test
    void missingOrderIdShouldFail() {

        mockPreparation();

        when(inventoryService.decreaseStock("book001", 2))
                .thenReturn(createProduct(300));

        when(orderRepository.save(any(Order.class)))
                .thenReturn(new Order());

        assertThrows(
                IllegalStateException.class,
                () -> creationService.createOrders(
                        createRequest(), 10L,
                        "測試買家", REQUEST_KEY
                )
        );

        verifyNoInteractions(
                outboxRepository,
                submissionRepository
        );
    }

    // 測試 6：通知事件必須記錄正確的賣家及訂單
    @Test
    void shouldCreateCorrectNotificationEvent() {

        mockPreparation();
        mockOrderSave();

        when(inventoryService.decreaseStock("book001", 2))
                .thenReturn(createProduct(300));

        creationService.createOrders(
                createRequest(), 10L,
                "測試買家", REQUEST_KEY
        );

        ArgumentCaptor<OrderNotificationOutbox> captor =
                ArgumentCaptor.forClass(
                        OrderNotificationOutbox.class);

        verify(outboxRepository).insert(captor.capture());

        OrderNotificationOutbox event = captor.getValue();

        assertEquals("order001", event.getOrderId());
        assertEquals("order001", event.getId());
        assertEquals(20L, event.getSellerId());
        assertEquals("book001", event.getProductId());
        assertEquals("二手課本", event.getProductName());
        assertEquals("pending", event.getStatus());
        assertEquals(0, event.getAttempts());
    }

    // 測試 7：通知事件儲存失敗時，不能完成提交紀錄
    @Test
    void notificationEventSaveFailureShouldStopCheckout() {

        mockPreparation();
        mockOrderSave();

        when(inventoryService.decreaseStock("book001", 2))
                .thenReturn(createProduct(300));

        // 模擬 MongoDB 儲存待通知事件時發生錯誤
        when(outboxRepository.insert(any(OrderNotificationOutbox.class)))
                .thenThrow(new IllegalStateException(
                        "通知事件儲存失敗"
                ));

        assertThrows(
                IllegalStateException.class,
                () -> creationService.createOrders(
                        createRequest(), 10L,
                        "測試買家", REQUEST_KEY
                )
        );

        // 通知事件失敗後，不能再完成結帳提交紀錄
        verify(submissionRepository, never())
                .save(any(OrderSubmission.class));
    }

    // 測試 8：買完最後一件使商品轉為 sold 且庫存為 0 時，仍可正常建立訂單
    @Test
    void shouldCreateOrderWhenLastItemMarksProductSold() {

        mockPreparation();
        mockOrderSave();

        Product soldOutProduct = mock(Product.class);
        when(soldOutProduct.getSellerId()).thenReturn(20L);
        when(soldOutProduct.getName()).thenReturn("二手課本");
        when(soldOutProduct.getPrice()).thenReturn(300);
        when(soldOutProduct.getType()).thenReturn("direct");
        when(soldOutProduct.getStatus()).thenReturn("sold");
        when(soldOutProduct.getQuantity()).thenReturn(0);
        when(soldOutProduct.getShipping()).thenReturn(List.of("meet"));
        when(soldOutProduct.getImage()).thenReturn("");

        when(inventoryService.decreaseStock("book001", 2))
                .thenReturn(soldOutProduct);

        List<Order> result = creationService.createOrders(
                createRequest(),
                10L,
                "測試買家",
                REQUEST_KEY
        );

        assertEquals(1, result.size());
        assertEquals("order001", result.get(0).getId());
    }
}
