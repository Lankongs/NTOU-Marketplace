
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.UUID;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import org.bson.Document;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

import static org.junit.jupiter.api.Assertions.*;

public class OrderDetailMongoTest {

    private static final String TEST_CLUSTER =
            "ntou-test-cluster.nwtvlsm.mongodb.net";

    private static final String TEST_USER =
            "ntou_order_test_user";

    private static final String ORDER_ID =
            "order-detail-test-001";

    private static final long BUYER_ID = 100L;
    private static final long SELLER_ID = 200L;
    private static final long OTHER_MEMBER_ID = 300L;

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private OrderRepository orderRepository;

    private String databaseName;

    @BeforeEach
    void setUp() {

        // 從環境變數取得獨立測試資料庫連線
        String uri = System.getenv("TEST_MONGODB_URI");

        if (uri == null || uri.isBlank()) {
            throw new IllegalStateException(
                    "請先設定 TEST_MONGODB_URI");
        }

        // 確保連到指定的獨立測試 Cluster
        // 避免誤用團隊的開發資料庫
        ConnectionString connectionString =
                new ConnectionString(uri);

        if (!connectionString.isSrvProtocol()
                || !connectionString.getHosts()
                        .equals(List.of(TEST_CLUSTER))
                || !TEST_USER.equals(
                        connectionString.getUsername())) {

            throw new IllegalStateException(
                    "測試必須使用獨立的 MongoDB 測試 Cluster 與測試帳號");
        }

        // 每次測試都產生新的暫時資料庫名稱
        databaseName = "ntou_it_"
                + UUID.randomUUID()
                        .toString()
                        .replace("-", "")
                        .substring(0, 16);

        mongoClient = MongoClients.create(uri);

        var databaseFactory =
                new SimpleMongoClientDatabaseFactory(
                        mongoClient,
                        databaseName
                );

        mongoTemplate =
                new MongoTemplate(databaseFactory);

        // 透過真正的 Spring Data Repository
        // 執行 MongoDB 查詢
        MongoRepositoryFactory repositoryFactory =
                new MongoRepositoryFactory(mongoTemplate);

        orderRepository = repositoryFactory.getRepository(
                OrderRepository.class
        );

        // 建立測試用訂單資料
        insertTestOrder();
    }

    private void insertTestOrder() {

        Document order = new Document()
                .append("_id", ORDER_ID)
                .append("buyerId", BUYER_ID)
                .append("sellerId", SELLER_ID)
                .append("buyerName", "測試買家")
                .append("sellerName", "測試賣家")
                .append("status", "processing")
                .append("items", List.of())
                .append("subtotal", 100)
                .append("shippingFee", 0)
                .append("totalAmount", 100);

        // 使用 Order 類別對應的真正 collection
        String collectionName =
                mongoTemplate.getCollectionName(Order.class);

        mongoTemplate.getCollection(collectionName)
                .insertOne(order);
    }

    @AfterEach
    void tearDown() {

        if (mongoClient == null) {
            return;
        }

        try {
            // 只能刪除本測試產生的暫時資料庫
            if (databaseName != null
                    && databaseName.matches(
                            "ntou_it_[0-9a-f]{16}")) {

                mongoClient.getDatabase(databaseName)
                        .drop();
            }
        } finally {
            mongoClient.close();
        }
    }

    // 測試 1：買家可以查到自己的訂單
    @Test
    void buyerShouldSeeOwnOrder() {

        var result =
                orderRepository.findVisibleOrderById(
                        ORDER_ID,
                        BUYER_ID
                );

        assertTrue(result.isPresent());

        assertEquals(
                ORDER_ID,
                result.get().getId()
        );
    }

    // 測試 2：賣家可以查到自己的訂單
    @Test
    void sellerShouldSeeOwnOrder() {

        var result =
                orderRepository.findVisibleOrderById(
                        ORDER_ID,
                        SELLER_ID
                );

        assertTrue(result.isPresent());

        assertEquals(
                ORDER_ID,
                result.get().getId()
        );
    }

    // 測試 3：無關會員不能查到訂單
    @Test
    void unrelatedMemberShouldNotSeeOrder() {

        var result =
                orderRepository.findVisibleOrderById(
                        ORDER_ID,
                        OTHER_MEMBER_ID
                );

        assertTrue(result.isEmpty());
    }

    // 測試 4：不存在的訂單不能查到
    @Test
    void nonexistentOrderShouldNotBeFound() {

        var result =
                orderRepository.findVisibleOrderById(
                        "order-does-not-exist",
                        BUYER_ID
                );

        assertTrue(result.isEmpty());
    }
}
