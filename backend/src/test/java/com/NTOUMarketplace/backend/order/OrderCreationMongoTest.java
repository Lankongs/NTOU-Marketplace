
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.NTOUMarketplace.backend.cart.Cart;
import com.NTOUMarketplace.backend.cart.CartRepository;
import com.NTOUMarketplace.backend.cart.CartOrderSyncService;
import com.NTOUMarketplace.backend.cart.CartItem;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class OrderCreationMongoTest {

    private static final String EXPECTED_HOST =
            "ntou-test-cluster.nwtvlsm.mongodb.net";

    private static final String DB_PREFIX = "ntou_it_";
    private static final Long BUYER_ID = 100L;
    private static final Long SELLER_A = 201L;
    private static final Long SELLER_B = 202L;

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private TransactionTemplate transactionTemplate;

    private OrderRepository orderRepository;
    private MemberRepository memberRepository;
    private OrderSubmissionRepository submissionRepository;
    private OrderNotificationOutboxRepository outboxRepository;
    private CartRepository cartRepository;

    private OrderCheckoutPreparationService preparationService;
    private OrderCreationService creationService;

    private String databaseName;

    @BeforeEach
    void setUp() {

        // 確保只連接自己的測試 Cluster
        String uri = System.getenv("TEST_MONGODB_URI");

        if (uri == null || uri.isBlank()) {
            throw new IllegalStateException(
                    "尚未設定 TEST_MONGODB_URI");
        }

        ConnectionString connectionString =
                new ConnectionString(uri);

        if (connectionString.getHosts().size() != 1
                || !EXPECTED_HOST.equalsIgnoreCase(
                        connectionString.getHosts().get(0))) {

            throw new IllegalStateException(
                    "不是指定的獨立測試 Cluster，停止測試");
        }

        // 資料庫名稱不能超過 Atlas 限制
        databaseName = DB_PREFIX
                + UUID.randomUUID()
                        .toString()
                        .replace("-", "")
                        .substring(0, 16);

        mongoClient = MongoClients.create(uri);

        SimpleMongoClientDatabaseFactory databaseFactory =
                new SimpleMongoClientDatabaseFactory(
                        mongoClient, databaseName);

        mongoTemplate = new MongoTemplate(databaseFactory);

        // 使用 MongoDB 真正的交易管理器
        MongoTransactionManager transactionManager =
                new MongoTransactionManager(databaseFactory);

        transactionTemplate =
                new TransactionTemplate(transactionManager);

        // 建立本次測試需要的 Collections
        // 在 Transaction 外建立，避免交易內建表限制
        mongoTemplate.createCollection(Product.class);
        mongoTemplate.createCollection(Order.class);
        mongoTemplate.createCollection(OrderSubmission.class);
        mongoTemplate.createCollection( OrderNotificationOutbox.class);
        mongoTemplate.createCollection(Cart.class);

        // 建立真正使用 MongoDB 的 Repository
        MongoRepositoryFactory repositoryFactory =
                new MongoRepositoryFactory(mongoTemplate);

        orderRepository = repositoryFactory.getRepository(
                OrderRepository.class);

        submissionRepository = repositoryFactory.getRepository(
                OrderSubmissionRepository.class);

        outboxRepository = repositoryFactory.getRepository(
                OrderNotificationOutboxRepository.class);


        cartRepository = repositoryFactory.getRepository(
                CartRepository.class);

        // 只有結帳準備資料使用 Mockito
        preparationService = mock(
                OrderCheckoutPreparationService.class);

        OrderInventoryService inventoryService =
                new OrderInventoryService(mongoTemplate);

        OrderSubmissionService submissionService =
                new OrderSubmissionService(
                        submissionRepository);

        CartOrderSyncService cartOrderSyncService =
                new CartOrderSyncService(cartRepository);

        creationService = new OrderCreationService(
                preparationService,
                inventoryService,
                orderRepository,
                org.mockito.Mockito.mock(
                        com.NTOUMarketplace.backend.auth.MemberRepository.class
                ),
                submissionService,
                submissionRepository,
                outboxRepository,
                cartOrderSyncService
        );
    }

    @AfterEach
    void tearDown() {

        try {
            if (mongoTemplate != null
                    && databaseName != null
                    && databaseName.matches(
                            "ntou_it_[0-9a-f]{16}")) {

                mongoTemplate.getDb().drop();
            }
        } finally {
            if (mongoClient != null) {
                mongoClient.close();
            }
        }
    }

    // 建立測試商品
    private void insertProduct(
            String productId,
            Long sellerId,
            int quantity) {

        Document product = new Document()
                .append("_id", productId)
                .append("name", "測試二手課本")
                .append("sellerId", sellerId)
                .append("price", 100)
                .append("quantity", quantity)
                .append("type", "direct")
                .append("status", "selling")
                .append("shipping", List.of("meet"));

        mongoTemplate.getDb()
                .getCollection(
                        mongoTemplate.getCollectionName(
                                Product.class))
                .insertOne(product);
    }

    // 查詢真正的 MongoDB 庫存
    private int getStock(String productId) {

        Document product = mongoTemplate.getDb()
                .getCollection(
                        mongoTemplate.getCollectionName(
                                Product.class))
                .find(eq("_id", productId))
                .first();

        assertNotNull(product);

        return product.getInteger("quantity");
    }

    private CreateOrderRequest.Group group(
            String productId) {
            
        return new CreateOrderRequest.Group(
                List.of(new CreateOrderRequest.Item(
                        productId, 1, 100)),
                "meet",
                Map.of("place", "海大校園"),
                0
        );
    }

    private OrderCheckoutPreparationService.PreparedOrder
            preparedOrder(
                    String productId,
                    Long sellerId) {

        return new OrderCheckoutPreparationService.PreparedOrder(
                sellerId,
                "meet",
                0,
                100,
                100,
                List.of(
                        new OrderCheckoutPreparationService.PreparedItem(
                                productId,
                                "測試二手課本",
                                100,
                                1
                        )
                )
        );
    }

    // 測試一：全部成功時一起提交
    @Test
    void successfulCheckoutShouldCommitAllData() {

        insertProduct("test-product-a", SELLER_A, 5);


        // 建立買家的購物車
        // 商品 A 有 5 件，另一件商品不參與本次結帳
        Cart cart = new Cart(BUYER_ID);

        cart.setItems(new ArrayList<>(List.of(
                new CartItem(
                        "test-product-a", "default", 5
                ),
                new CartItem(
                        "test-product-untouched", "default", 2
                )
        )));

        cartRepository.save(cart);


        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(group("test-product-a")));

        when(preparationService.prepare(
            org.mockito.ArgumentMatchers.eq(request),
            org.mockito.ArgumentMatchers.eq(BUYER_ID)))
                .thenReturn(List.of(
                        preparedOrder(
                                "test-product-a", SELLER_A)));

        String requestKey = UUID.randomUUID().toString();

        List<Order> result = transactionTemplate.execute(
                status -> creationService.createOrders(
                        request,
                        BUYER_ID,
                        "測試買家",
                        requestKey
                )
        );

        assertNotNull(result);
        assertEquals(1, result.size());

        assertEquals(4, getStock("test-product-a"));
        assertEquals(1, orderRepository.count());
        assertEquals(1, submissionRepository.count());
        assertEquals(1, outboxRepository.count());


        // ========================================
        // 驗證下單後購物車的數量
        // ========================================

        // 從 MongoDB 重新取得購物車
        Cart updatedCart = cartRepository
                .findByUserId(BUYER_ID)
                .orElseThrow();

        // 原本兩種商品，下單後仍然保留兩種
        assertEquals(2, updatedCart.getItems().size());

        // 商品 A 原本 5 件，購買 1 件，應剩下 4 件
        CartItem purchasedItem = updatedCart.getItems()
                .stream()
                .filter(item -> "test-product-a".equals(
                        item.getProductId()))
                .findFirst()
                .orElseThrow();

        assertEquals(4, purchasedItem.getQuantity());

        // 沒有購買的商品仍然維持 2 件
        CartItem untouchedItem = updatedCart.getItems()
                .stream()
                .filter(item -> "test-product-untouched".equals(
                        item.getProductId()))
                .findFirst()
                .orElseThrow();

        assertEquals(2, untouchedItem.getQuantity());


        assertTrue(result.get(0).isInventoryAdjusted());
        assertFalse(result.get(0).isInventoryRestored());
    }

    // 測試二：第二位賣家庫存不足時全部回滾
    @Test
    void failedCheckoutShouldRollbackAllData() {

        // A 有庫存，B 沒有庫存
        insertProduct("test-product-a", SELLER_A, 5);
        insertProduct("test-product-b", SELLER_B, 0);


        // 建立下單前的購物車資料
        Cart cart = new Cart(BUYER_ID);

        cart.setItems(new ArrayList<>(List.of(
                new CartItem(
                        "test-product-a", "default", 5
                ),
                new CartItem(
                        "test-product-b", "default", 1
                )
        )));

        cartRepository.save(cart);


        CreateOrderRequest request =
                new CreateOrderRequest(List.of(
                        group("test-product-a"),
                        group("test-product-b")
                ));

        // 模擬結帳預覽時兩組商品都可購買
        // 但真正扣庫存時，B 已經售完
        when(preparationService.prepare(
            org.mockito.ArgumentMatchers.eq(request),
            org.mockito.ArgumentMatchers.eq(BUYER_ID)))
                .thenReturn(List.of(
                        preparedOrder(
                                "test-product-a", SELLER_A),
                        preparedOrder(
                                "test-product-b", SELLER_B)
                ));

        String requestKey = UUID.randomUUID().toString();

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> transactionTemplate.execute(
                                status -> creationService.createOrders(
                                        request,
                                        BUYER_ID,
                                        "測試買家",
                                        requestKey
                                )
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        // 第一位賣家的庫存也要回復
        assertEquals(5, getStock("test-product-a"));
        assertEquals(0, getStock("test-product-b"));

        // 訂單、通知、提交紀錄都不能留下
        assertEquals(0, orderRepository.count());
        assertEquals(0, outboxRepository.count());
        assertEquals(0, submissionRepository.count());


        // ========================================
        // 驗證下單失敗時購物車不會改變
        // ========================================

        Cart unchangedCart = cartRepository
                .findByUserId(BUYER_ID)
                .orElseThrow();

        CartItem itemA = unchangedCart.getItems()
                .stream()
                .filter(item -> "test-product-a".equals(
                        item.getProductId()))
                .findFirst()
                .orElseThrow();

        CartItem itemB = unchangedCart.getItems()
                .stream()
                .filter(item -> "test-product-b".equals(
                        item.getProductId()))
                .findFirst()
                .orElseThrow();

        assertEquals(5, itemA.getQuantity());
        assertEquals(1, itemB.getQuantity());

    }


    // ========================================
    // 測試購物車已扣減後，整筆交易仍能回滾
    // ========================================
    @Test
    void checkoutShouldRollbackCartAfterCreation() {

        // 1. 建立商品，庫存為 5 件
        insertProduct("rollback-product", SELLER_A, 5);

        // 2. 建立購物車，原本有 5 件
        Cart cart = new Cart(BUYER_ID);

        cart.setItems(new ArrayList<>(List.of(
                new CartItem(
                        "rollback-product", "default", 5
                )
        )));

        cartRepository.save(cart);

        // 3. 建立購買 1 件的訂單請求
        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(group("rollback-product"))
                );

        when(preparationService.prepare(
                org.mockito.ArgumentMatchers.eq(request),
                org.mockito.ArgumentMatchers.eq(BUYER_ID)
        )).thenReturn(List.of(
                preparedOrder("rollback-product", SELLER_A)
        ));

        String requestKey = UUID.randomUUID().toString();

        // 4. 開始 MongoDB Transaction
        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate.execute(status -> {

                    // 原本的下單流程正常執行
                    List<Order> orders =
                            creationService.createOrders(
                                    request,
                                    BUYER_ID,
                                    "測試買家",
                                    requestKey
                            );

                    assertEquals(1, orders.size());

                    // 確認交易內購物車已經扣成 4 件
                    Cart updatedCart = cartRepository
                            .findByUserId(BUYER_ID)
                            .orElseThrow();

                    assertEquals(
                            4,
                            updatedCart.getItems()
                                    .get(0).getQuantity()
                    );

                    // 故意發生錯誤，讓整筆交易回滾
                    throw new IllegalStateException(
                            "測試：強制回滾"
                    );
                })
        );

        // 5. 確認確實是我們故意造成的錯誤
        assertEquals(
                "測試：強制回滾",
                exception.getMessage()
        );

        // 6. 交易失敗後，商品庫存應恢復為 5
        assertEquals(
                5,
                getStock("rollback-product")
        );

        // 7. 購物車也應恢復為 5 件
        Cart unchangedCart = cartRepository
                .findByUserId(BUYER_ID)
                .orElseThrow();

        assertEquals(
                5,
                unchangedCart.getItems()
                        .get(0).getQuantity()
        );

        // 8. 不應留下任何訂單相關資料
        assertEquals(0, orderRepository.count());
        assertEquals(0, submissionRepository.count());
        assertEquals(0, outboxRepository.count());
    }


    // ========================================
    // 測試同一筆訂單重複提交不會重複扣減
    // ========================================
    @Test
    void duplicateCheckoutShouldNotDeductTwice() {

        // 1. 建立測試商品，庫存 5 件
        insertProduct("duplicate-product", SELLER_A, 5);

        // 2. 建立購物車，原本有 5 件
        Cart cart = new Cart(BUYER_ID);

        cart.setItems(new ArrayList<>(List.of(
                new CartItem(
                        "duplicate-product", "default", 5
                )
        )));

        cartRepository.save(cart);

        // 3. 建立購買 1 件的訂單
        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(group("duplicate-product"))
                );

        when(preparationService.prepare(
                org.mockito.ArgumentMatchers.eq(request),
                org.mockito.ArgumentMatchers.eq(BUYER_ID)
        )).thenReturn(List.of(
                preparedOrder("duplicate-product", SELLER_A)
        ));

        // 4. 產生一次 requestKey
        // 第二次下單必須使用相同的 key
        String requestKey = UUID.randomUUID().toString();

        // 5. 第一次下單
        List<Order> firstResult =
                transactionTemplate.execute(
                        status -> creationService.createOrders(
                                request,
                                BUYER_ID,
                                "測試買家",
                                requestKey
                        )
                );

        assertNotNull(firstResult);
        assertEquals(1, firstResult.size());

        // 6. 確認第一次下單的資料
        assertEquals(4, getStock("duplicate-product"));
        assertEquals(1, orderRepository.count());
        assertEquals(1, submissionRepository.count());
        assertEquals(1, outboxRepository.count());

        Cart firstCart = cartRepository
                .findByUserId(BUYER_ID)
                .orElseThrow();

        assertEquals(
                4,
                firstCart.getItems().get(0).getQuantity()
        );

        // 7. 使用相同 requestKey 再次提交
        // 目前設計預期後端拒絕重複提交
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> transactionTemplate.execute(
                        status -> creationService.createOrders(
                                request,
                                BUYER_ID,
                                "測試買家",
                                requestKey
                        )
                )
        );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        // 8. 再次確認資料沒有被重複修改
        assertEquals(4, getStock("duplicate-product"));

        Cart secondCart = cartRepository
                .findByUserId(BUYER_ID)
                .orElseThrow();

        assertEquals(
                4,
                secondCart.getItems().get(0).getQuantity()
        );

        // 9. 訂單與通知也不能重複建立
        assertEquals(1, orderRepository.count());
        assertEquals(1, submissionRepository.count());
        assertEquals(1, outboxRepository.count());
    }


    // ========================================
    // 測試相同 UUID 同時提交不會重複下單
    // ========================================
    @Test
    void concurrentCheckoutWithSameUuidShouldCreateOnlyOnce()
            throws Exception {

        // 1. 建立測試商品，庫存 5 件
        insertProduct("concurrent-product", SELLER_A, 5);

        // 2. 建立購物車
        Cart cart = new Cart(BUYER_ID);
        cart.setItems(new ArrayList<>(List.of(
                new CartItem(
                        "concurrent-product", "default", 5
                )
        )));
        cartRepository.save(cart);

        // 3. 建立下單請求
        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(group("concurrent-product"))
                );

        
        when(preparationService.prepare(
                org.mockito.ArgumentMatchers.eq(request),
                org.mockito.ArgumentMatchers.eq(BUYER_ID)
        )).thenReturn(List.of(
                preparedOrder("concurrent-product", SELLER_A)
        ));


        // 兩個執行緒共用同一 UUID
        String requestKey = UUID.randomUUID().toString();

        // 4. 建立兩個執行緒
        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            java.util.concurrent.Callable<Boolean> task = () -> {

                // 通知主執行緒已準備好
                ready.countDown();

                // 等待一起開始
                if (!start.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "等待並行測試開始逾時");
                }

                try {
                    transactionTemplate.execute(
                            status -> creationService.createOrders(
                                    request,
                                    BUYER_ID,
                                    "測試買家",
                                    requestKey
                            )
                    );

                    return true;

                } catch (RuntimeException ex) {

                    // 一個請求可能因重複 UUID
                    // 或 MongoDB 交易衝突失敗
                    System.out.println(
                            "並行請求未成功：" +
                            ex.getClass().getSimpleName()
                    );

                    return false;
                }
            };

            // 5. 同時送出兩個任務
            Future<Boolean> first = executor.submit(task);
            Future<Boolean> second = executor.submit(task);

            assertTrue(
                    ready.await(30, TimeUnit.SECONDS),
                    "兩個執行緒未準備完成"
            );

            start.countDown();

            boolean firstSuccess =
                    first.get(120, TimeUnit.SECONDS);

            boolean secondSuccess =
                    second.get(120, TimeUnit.SECONDS);

            // 6. 應該只有一個請求成功
            int successCount =
                    (firstSuccess ? 1 : 0)
                    + (secondSuccess ? 1 : 0);

            assertEquals(
                    1,
                    successCount,
                    "相同 UUID 應只有一次成功下單"
            );

            // 7. 驗證 MongoDB 實際資料
            assertEquals(
                    4,
                    getStock("concurrent-product")
            );

            assertEquals(1, orderRepository.count());
            assertEquals(1, submissionRepository.count());
            assertEquals(1, outboxRepository.count());

            // 8. 驗證購物車只扣除一次
            Cart resultCart = cartRepository
                    .findByUserId(BUYER_ID)
                    .orElseThrow();

            assertEquals(
                    4,
                    resultCart.getItems().get(0).getQuantity()
            );

        } finally {
            executor.shutdownNow();
        }
    }

    // 測試：UUID 已取消，不能再預留相同 UUID
    @Test
    void cancelledUuidShouldBlockFutureCheckout() {

        String requestKey = UUID.randomUUID().toString();

        OrderSubmissionService service =
                new OrderSubmissionService(submissionRepository);

        // 第一步：真正寫入 MongoDB 的取消紀錄
        OrderSubmission cancelled =
                service.cancelSubmission(BUYER_ID, requestKey);

        assertEquals("cancelled", cancelled.getStatus());
        assertEquals(1, submissionRepository.count());

        // 第二步：嘗試在 MongoDB Transaction 內
        // 使用同一個 UUID 再次預留下單紀錄
        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> transactionTemplate.execute(status ->
                        service.reserve(BUYER_ID, requestKey)
                )
        );

        assertEquals(
                HttpStatus.CONFLICT,
                error.getStatusCode()
        );

        // 第三步：確認原本的取消紀錄仍存在
        OrderSubmission saved = submissionRepository
                .findById(BUYER_ID + ":" + requestKey)
                .orElseThrow();

        assertEquals("cancelled", saved.getStatus());
        assertTrue(saved.getOrderIds().isEmpty());

        // 取消 UUID 不應產生訂單或通知
        assertEquals(0, orderRepository.count());
        assertEquals(0, outboxRepository.count());
    }

    // 測試：已完成的 UUID 不能被取消
    @Test
    void completedUuidShouldRejectCancellation() {

        String requestKey = UUID.randomUUID().toString();

        OrderSubmission submission =
                OrderSubmission.create(BUYER_ID, requestKey);

        submission.markCompleted(
                List.of("test-order-001")
        );

        // 真正保存到 MongoDB
        submissionRepository.insert(submission);

        OrderSubmissionService service =
                new OrderSubmissionService(submissionRepository);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.cancelSubmission(BUYER_ID, requestKey)
        );

        assertEquals(
                HttpStatus.CONFLICT,
                error.getStatusCode()
        );

        // 不能把 completed 改成 cancelled
        OrderSubmission saved = submissionRepository
                .findById(BUYER_ID + ":" + requestKey)
                .orElseThrow();

        assertEquals("completed", saved.getStatus());
        assertEquals(
                List.of("test-order-001"),
                saved.getOrderIds()
        );
    }


}
