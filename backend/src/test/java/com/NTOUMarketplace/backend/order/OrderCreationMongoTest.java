
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.NTOUMarketplace.backend.product.Product;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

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
    private OrderSubmissionRepository submissionRepository;
    private OrderNotificationOutboxRepository outboxRepository;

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
        mongoTemplate.createCollection(
                OrderNotificationOutbox.class);

        // 建立真正使用 MongoDB 的 Repository
        MongoRepositoryFactory repositoryFactory =
                new MongoRepositoryFactory(mongoTemplate);

        orderRepository = repositoryFactory.getRepository(
                OrderRepository.class);

        submissionRepository = repositoryFactory.getRepository(
                OrderSubmissionRepository.class);

        outboxRepository = repositoryFactory.getRepository(
                OrderNotificationOutboxRepository.class);

        // 只有結帳準備資料使用 Mockito
        preparationService = mock(
                OrderCheckoutPreparationService.class);

        OrderInventoryService inventoryService =
                new OrderInventoryService(mongoTemplate);

        OrderSubmissionService submissionService =
                new OrderSubmissionService(
                        submissionRepository);

        creationService = new OrderCreationService(
                preparationService,
                inventoryService,
                orderRepository,
                submissionService,
                submissionRepository,
                outboxRepository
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
                        productId, 1)),
                "meet",
                Map.of("place", "海大校園")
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

        assertTrue(result.get(0).isInventoryAdjusted());
        assertFalse(result.get(0).isInventoryRestored());
    }

    // 測試二：第二位賣家庫存不足時全部回滾
    @Test
    void failedCheckoutShouldRollbackAllData() {

        // A 有庫存，B 沒有庫存
        insertProduct("test-product-a", SELLER_A, 5);
        insertProduct("test-product-b", SELLER_B, 0);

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
    }
}
