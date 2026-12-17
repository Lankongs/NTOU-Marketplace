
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

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

public class OrderStatusMongoTest {

    // 確保只能使用獨立測試環境
    private static final String TEST_CLUSTER =
            "ntou-test-cluster.nwtvlsm.mongodb.net";

    private static final String TEST_USER =
            "ntou_order_test_user";

    private static final String ORDER_ID =
            "status-order-001";

    private static final long BUYER_ID = 100L;
    private static final long SELLER_ID = 200L;
    private static final long OTHER_ID = 300L;

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private OrderStatusService statusService;

    private String databaseName;

    @BeforeEach
    void setUp() {

        String uri = System.getenv("TEST_MONGODB_URI");

        if (uri == null || uri.isBlank()) {
            throw new IllegalStateException(
                    "請先設定 TEST_MONGODB_URI");
        }

        // 確認連線目標是指定測試 Cluster 與帳號
        ConnectionString connectionString =
                new ConnectionString(uri);

        if (!connectionString.isSrvProtocol()
                || !connectionString.getHosts()
                        .equals(List.of(TEST_CLUSTER))
                || !TEST_USER.equals(
                        connectionString.getUsername())) {

            throw new IllegalStateException(
                    "不可使用團隊 MongoDB，請改用獨立測試 Cluster");
        }

        // 為每項測試建立獨立且名稱受控的暫時資料庫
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

        mongoTemplate = new MongoTemplate(databaseFactory);

        statusService = new OrderStatusService(mongoTemplate);

        // 建立本測試專用的 collection
        mongoTemplate.createCollection("orders");

        insertTestOrder();
    }

    // 建立一筆處理中、未付款、未出貨的測試訂單
    private void insertTestOrder() {

        Document item = new Document()
                .append("productId", "test-product-001")
                .append("name", "測試商品")
                .append("unitPrice", 100)
                .append("quantity", 2);

        Document order = new Document()
                .append("_id", ORDER_ID)
                .append("buyerId", BUYER_ID)
                .append("sellerId", SELLER_ID)
                .append("buyerName", "測試買家")
                .append("sellerName", "測試賣家")
                .append("shippingCode", "meet")
                .append("shippingMethod", "meet")
                .append("shippingFee", 0)
                .append("subtotal", 200)
                .append("totalAmount", 200)
                .append("items", List.of(item))
                .append("status", "processing")
                .append("paymentStatus", "pending")
                .append("shipmentStatus", "pending")
                .append("inventoryAdjusted", true)
                .append("inventoryRestored", false);

        mongoTemplate.getCollection("orders")
                .insertOne(order);
    }

    // 直接讀取資料庫，確認真正儲存的結果
    private Document getSavedOrder() {

        Document order =
                mongoTemplate.getCollection("orders")
                        .find(new Document("_id", ORDER_ID))
                        .first();

        assertNotNull(order, "測試訂單應該存在");

        return order;
    }

    // ==========================================
    // 測試 1：完整交易狀態流程
    // ==========================================

    @Test
    void shouldCompleteFullOrderStatusFlow() {

        Document initial = getSavedOrder();

        assertEquals(
                "processing",
                initial.getString("status")
        );
        assertEquals(
                "pending",
                initial.getString("paymentStatus")
        );
        assertEquals(
                "pending",
                initial.getString("shipmentStatus")
        );

        // 第一步：賣家確認收款
        statusService.confirmPayment(
                ORDER_ID,
                SELLER_ID
        );

        Document afterPayment = getSavedOrder();

        assertEquals(
                "paid",
                afterPayment.getString("paymentStatus")
        );

        assertNotNull(
                afterPayment.get("confirmedAt")
        );

        // 第二步：賣家確認面交交付
        statusService.shipOrder(
                ORDER_ID,
                SELLER_ID,
                null
        );

        Document afterShipment = getSavedOrder();

        assertEquals(
                "shipped",
                afterShipment.getString("shipmentStatus")
        );

        assertNotNull(
                afterShipment.get("shippedAt")
        );

        assertEquals("completed", afterShipment.getString("status"));
        assertEquals(afterShipment.get("shippedAt"), afterShipment.get("completedAt"));
        assertThrows(ResponseStatusException.class, () -> statusService.completeOrder(ORDER_ID, BUYER_ID));
        assertThrows(ResponseStatusException.class, () -> statusService.shipOrder(ORDER_ID, SELLER_ID, null));

        Document completed = getSavedOrder();

        assertEquals(
                "completed",
                completed.getString("status")
        );

        assertNotNull(
                completed.get("completedAt")
        );

        // 付款、出貨狀態仍須保留
        assertEquals(
                "paid",
                completed.getString("paymentStatus")
        );

        assertEquals(
                "shipped",
                completed.getString("shipmentStatus")
        );
    }

    // ==========================================
    // 測試 2：不能重複確認收款
    // ==========================================

    @Test
    void shouldRejectRepeatedPaymentConfirmation() {

        statusService.confirmPayment(
                ORDER_ID,
                SELLER_ID
        );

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

        assertEquals(
                "paid",
                getSavedOrder().getString("paymentStatus")
        );
    }

    // ==========================================
    // 測試 3：未付款不能出貨
    // ==========================================

    @Test
    void shouldRejectShipmentBeforePayment() {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.shipOrder(
                                ORDER_ID,
                                SELLER_ID,
                                null
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        Document order = getSavedOrder();

        assertEquals(
                "pending",
                order.getString("shipmentStatus")
        );

        assertNull(
                order.get("shippedAt")
        );
    }

    // ==========================================
    // 測試 4：未出貨不能完成交易
    // ==========================================

    @Test
    void shouldRejectCompletionBeforeShipment() {

        // 即使已付款，只要尚未出貨也不能完成
        statusService.confirmPayment(
                ORDER_ID,
                SELLER_ID
        );

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.completeOrder(
                                ORDER_ID,
                                BUYER_ID
                        )
                );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );

        assertEquals(
                "processing",
                getSavedOrder().getString("status")
        );
    }

    // ==========================================
    // 測試 5：其他會員不能確認收款
    // ==========================================

    @Test
    void unrelatedMemberCannotConfirmPayment() {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> statusService.confirmPayment(
                                ORDER_ID,
                                OTHER_ID
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        assertEquals(
                "pending",
                getSavedOrder().getString("paymentStatus")
        );
    }

    // ==========================================
    // 測試 6：已取消的訂單不能確認收款
    // ==========================================

    @Test
    void cancelledOrderCannotConfirmPayment() {

        // 直接修改本測試的訂單狀態
        mongoTemplate.getCollection("orders")
                .updateOne(
                        new Document("_id", ORDER_ID),
                        new Document(
                                "$set",
                                new Document("status", "cancelled")
                                        .append(
                                                "inventoryRestored",
                                                true
                                        )
                        )
                );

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

        Document order = getSavedOrder();

        assertEquals(
                "cancelled",
                order.getString("status")
        );

        assertEquals(
                "pending",
                order.getString("paymentStatus")
        );
    }

    // ==========================================
    // 測試後清除本次建立的暫時資料庫
    // ==========================================

    @AfterEach
    void tearDown() {

        if (mongoClient == null) {
            return;
        }

        try {
            // 只允許清除本測試隨機產生的資料庫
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
