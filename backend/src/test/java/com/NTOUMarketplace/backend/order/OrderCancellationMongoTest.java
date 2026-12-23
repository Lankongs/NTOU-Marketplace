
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

import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

public class OrderCancellationMongoTest {

    // 只允許使用我們自己的測試 Cluster
    private static final String TEST_CLUSTER =
            "ntou-test-cluster.nwtvlsm.mongodb.net";

    private static final String TEST_USER =
            "ntou_order_test_user";

    private static final long BUYER_ID = 100L;
    private static final long SELLER_ID = 200L;
    private static final long OTHER_MEMBER_ID = 300L;

    private static final String ORDER_ID = "cancel-order-001";
    private static final String PRODUCT_ID = "cancel-product-001";

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private TransactionTemplate transactionTemplate;

    private OrderCancellationService cancellationService;

    private String databaseName;

    @BeforeEach
    void setUp() {

        // 1. 取得獨立測試資料庫連線字串
        String uri = System.getenv("TEST_MONGODB_URI");

        if (uri == null || uri.isBlank()) {
            throw new IllegalStateException(
                    "請先設定 TEST_MONGODB_URI");
        }

        // 2. 防止連到團隊共用資料庫
        ConnectionString connectionString =
                new ConnectionString(uri);

        if (!connectionString.isSrvProtocol()
                || !connectionString.getHosts()
                        .equals(List.of(TEST_CLUSTER))
                || !TEST_USER.equals(
                        connectionString.getUsername())) {

            throw new IllegalStateException(
                    "只能使用指定的獨立測試 Cluster 與測試帳號");
        }

        // 3. 每個測試建立不同的暫時資料庫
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

        mongoTemplate = new MongoTemplate(
                databaseFactory
        );

        // 4. 建立真正的 MongoDB Transaction 管理器
        MongoTransactionManager transactionManager =
                new MongoTransactionManager(databaseFactory);

        transactionTemplate = new TransactionTemplate(
                transactionManager
        );

        // 5. 建立真正的取消訂單 Service
        cancellationService =
                new OrderCancellationService(
                        mongoTemplate
                );

        // 6. 在 Transaction 開始前建立 Collection
        // 避免建立 Collection 影響交易測試
        mongoTemplate.createCollection("products");
        mongoTemplate.createCollection("orders");

        // 7. 建立測試商品及訂單
        insertTestProduct();
        insertTestOrder();
    }

    // ==========================================
    // 測試資料：商品庫存為 3 件
    // ==========================================

    private void insertTestProduct() {

        Document product = new Document()
                .append("_id", PRODUCT_ID)
                .append("sellerId", SELLER_ID)
                .append("type", "direct")
                .append("name", "測試商品")
                .append("status", "selling")
                .append("price", 100)
                .append("quantity", 3);

        mongoTemplate.getCollection("products")
                .insertOne(product);
    }

    // ==========================================
    // 測試資料：買家已購買 2 件
    // ==========================================

    private void insertTestOrder() {

        Document item = new Document()
                .append("productId", PRODUCT_ID)
                .append("name", "測試商品")
                .append("unitPrice", 100)
                .append("quantity", 2);

        Document order = new Document()
                .append("_id", ORDER_ID)
                .append("buyerId", BUYER_ID)
                .append("sellerId", SELLER_ID)
                .append("buyerName", "測試買家")
                .append("sellerName", "測試賣家")
                .append("status", "processing")
                .append("paymentStatus", "pending")
                .append("shipmentStatus", "pending")
                .append("inventoryAdjusted", true)
                .append("inventoryRestored", false)
                .append("items", List.of(item))
                .append("subtotal", 200)
                .append("shippingFee", 0)
                .append("totalAmount", 200);

        mongoTemplate.getCollection("orders")
                .insertOne(order);
    }

    
    // 第一階段：提出取消申請
    private Order requestInTransaction(
            String orderId,
            Long memberId,
            String reason) {

        return transactionTemplate.execute(
                status -> cancellationService.cancelOrder(
                        orderId,
                        memberId,
                        reason
                )
        );
    }

    // 第二階段：另一方同意或拒絕
    private Order respondInTransaction(
            String orderId,
            Long memberId,
            String decision) {

        return transactionTemplate.execute(
                status -> cancellationService.respondCancellation(
                        orderId,
                        memberId,
                        decision
                )
        );
    }


    // 取得測試商品目前的庫存數量
    private int getProductQuantity() {

        Document product = mongoTemplate
                .getCollection("products")
                .find(new Document("_id", PRODUCT_ID))
                .first();

        assertNotNull(product, "找不到測試商品");

        return product.getInteger("quantity");
    }

    // 取得測試訂單在 MongoDB 中的原始資料
    private Document getOrderDocument() {

        Document order = mongoTemplate
                .getCollection("orders")
                .find(new Document("_id", ORDER_ID))
                .first();

        assertNotNull(order, "找不到測試訂單");

        return order;
    }



    
    // 測試 1：買家申請，賣家同意，庫存恢復一次
    @Test
    void successfulCancellationShouldRestoreInventory() {

        // 一開始商品剩餘 3 件
        assertEquals(3, getProductQuantity());

        // 第一階段：買家提出申請
        Order request = requestInTransaction(
                ORDER_ID,
                BUYER_ID,
                "不需要了"
        );

        assertNotNull(request);

        Document pendingOrder = getOrderDocument();

        // 申請時不能直接取消
        assertEquals(
                "processing",
                pendingOrder.getString("status")
        );

        assertEquals(
                "pending",
                pendingOrder.getString("cancelStatus")
        );

        // 申請時不能恢復庫存
        assertEquals(3, getProductQuantity());

        // 第二階段：賣家同意取消
        Order result = respondInTransaction(
                ORDER_ID,
                SELLER_ID,
                "approve"
        );

        assertNotNull(result);

        Document savedOrder = getOrderDocument();

        // 訂單正式取消
        assertEquals(
                "cancelled",
                savedOrder.getString("status")
        );

        assertEquals(
                "approved",
                savedOrder.getString("cancelStatus")
        );

        assertEquals(
                true,
                savedOrder.getBoolean("inventoryRestored")
        );

        // 原本 3 件，恢復買家購買的 2 件
        assertEquals(5, getProductQuantity());
    }


    // ==========================================
    // 測試 2：重複取消不能重複恢復庫存
    // ==========================================

    
    @Test
    void repeatedCancellationShouldNotRestoreTwice() {

        // 買家提出取消申請
        requestInTransaction(
                ORDER_ID,
                BUYER_ID,
                "第一次取消"
        );

        // 賣家同意，商品庫存從 3 恢復為 5
        respondInTransaction(
                ORDER_ID,
                SELLER_ID,
                "approve"
        );

        assertEquals(5, getProductQuantity());

        // 再次同意同一張訂單，應該失敗
        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> respondInTransaction(
                                ORDER_ID,
                                SELLER_ID,
                                "approve"
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        // 確保庫存沒有從 5 變成 7
        assertEquals(5, getProductQuantity());

        assertEquals(
                "cancelled",
                getOrderDocument().getString("status")
        );
    }


    // ==========================================
    // 測試 3：非買家不能取消
    // ==========================================

    
    @Test
    void unrelatedMemberShouldNotCancelOrder() {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> requestInTransaction(
                                ORDER_ID,
                                OTHER_MEMBER_ID,
                                "想取消別人的訂單"
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        // 訂單不能被更動
        Document savedOrder = getOrderDocument();

        assertEquals(
                "processing",
                savedOrder.getString("status")
        );

        assertNull(savedOrder.get("cancelStatus"));

        // 庫存不能被更動
        assertEquals(3, getProductQuantity());
    }

    // ==========================================
    // 測試 4：商品恢復失敗時，整筆交易回滾
    // ==========================================

    
    @Test
    void failedInventoryRestoreShouldRollback() {

        // 第一階段：買家提出取消申請
        requestInTransaction(
                ORDER_ID,
                BUYER_ID,
                "不需要了"
        );

        // 模擬商品遺失，只影響獨立測試資料庫
        mongoTemplate.getCollection("products")
                .deleteOne(
                        new Document("_id", PRODUCT_ID)
                );

        // 第二階段：賣家同意取消
        // 但因為商品不存在，庫存恢復應該失敗
        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> respondInTransaction(
                                ORDER_ID,
                                SELLER_ID,
                                "approve"
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        Document savedOrder = getOrderDocument();

        // Transaction 回滾後，訂單不能被取消
        assertEquals(
                "processing",
                savedOrder.getString("status")
        );

        // 應維持等待取消回覆，而不是 approved
        assertEquals(
                "pending",
                savedOrder.getString("cancelStatus")
        );

        // 不能標記庫存已恢復
        assertEquals(
                false,
                savedOrder.getBoolean("inventoryRestored")
        );

        // 不能記錄取消成功的時間
        assertNull(savedOrder.get("cancelledAt"));
    }

    // ==========================================
    // 測試結束：清除本測試建立的暫時資料庫
    // ==========================================

    @AfterEach
    void tearDown() {

        if (mongoClient == null) {
            return;
        }

        try {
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
}
