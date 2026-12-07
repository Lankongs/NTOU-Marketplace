
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import static org.junit.jupiter.api.Assertions.*;

public class OrderNotificationMongoTest {

    private static final String TEST_DB_PREFIX = "ntou_it_";

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private OrderNotificationClaimService claimService;

    private String databaseName;

    @BeforeEach
    void setUp() {

        // 只能使用獨立測試環境
        String testUri = System.getenv("TEST_MONGODB_URI");

        if (testUri == null || testUri.isBlank()) {
            throw new IllegalStateException(
                    "請先設定 TEST_MONGODB_URI，"
                    + "不能使用團隊開發資料庫"
            );
        }

        // 只允許連線到你建立的測試 Cluster
        // 若 Atlas 網址不是這個名稱，請先確認實際測試環境
        String expectedHost =
                "ntou-test-cluster.nwtvlsm.mongodb.net";

        com.mongodb.ConnectionString connectionString =
                new com.mongodb.ConnectionString(testUri);

        if (connectionString.getHosts().size() != 1
                || !expectedHost.equalsIgnoreCase(
                        connectionString.getHosts().get(0))) {

            throw new IllegalStateException(
                    "TEST_MONGODB_URI 不是指定的測試 Cluster，"
                    + "已停止執行"
            );
        }

        // 每個測試使用完全不同的隨機資料庫
        databaseName = TEST_DB_PREFIX
        + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);

        mongoClient = MongoClients.create(testUri);

        mongoTemplate = new MongoTemplate(
                new SimpleMongoClientDatabaseFactory(
                        mongoClient,
                        databaseName
                )
        );

        claimService =
                new OrderNotificationClaimService(mongoTemplate);
    }

    @AfterEach
    void tearDown() {

        try {
            if (mongoTemplate != null
                    && databaseName != null
                    && databaseName.matches(
                            "ntou_it_[0-9a-f]{32}")) {

                // 只清理由本次測試產生的資料庫
                mongoTemplate.getDb().drop();
            }
        } finally {
            if (mongoClient != null) {
                mongoClient.close();
            }
        }
    }

    // 建立一筆真正存入 MongoDB 的待通知事件
    private void insertPendingEvent() {

        OrderNotificationOutbox event =
                OrderNotificationOutbox.create(
                        "order001",
                        20L,
                        "book001",
                        "二手課本"
                );

        mongoTemplate.insert(event);
    }

    // 從 MongoDB 重新讀取事件
    private OrderNotificationOutbox findEvent() {

        return mongoTemplate.findById(
                "order001",
                OrderNotificationOutbox.class
        );
    }

    // 測試 1：正常領取應更新資料庫
    @Test
    void shouldClaimPendingEventInMongoDB() {

        insertPendingEvent();

        OrderNotificationOutbox claimed =
                claimService.claim("order001");

        assertNotNull(claimed);
        assertEquals("processing", claimed.getStatus());
        assertEquals(1, claimed.getAttempts());

        assertNotNull(claimed.getClaimToken());
        assertNotNull(claimed.getLeaseUntil());

        // 再次查詢，確認 MongoDB 真的已更新
        OrderNotificationOutbox saved = findEvent();

        assertNotNull(saved);
        assertEquals("processing", saved.getStatus());
        assertEquals(1, saved.getAttempts());

        assertEquals(
                claimed.getClaimToken(),
                saved.getClaimToken()
        );
    }

    // 測試 2：尚未到重試時間就不能領取
    @Test
    void shouldNotClaimBeforeRetryTime() {

        insertPendingEvent();

        // 將下次重試設定為一小時後
        mongoTemplate.updateFirst(
                Query.query(
                        Criteria.where("id").is("order001")
                ),
                new Update().set(
                        "nextRetryAt",
                        Instant.now().plusSeconds(3600)
                ),
                OrderNotificationOutbox.class
        );

        OrderNotificationOutbox result =
                claimService.claim("order001");

        assertNull(result);

        OrderNotificationOutbox saved = findEvent();

        assertNotNull(saved);
        assertEquals("pending", saved.getStatus());
        assertEquals(0, saved.getAttempts());

        // 將重試時間改為一分鐘前
        mongoTemplate.updateFirst(
                Query.query(
                        Criteria.where("id").is("order001")
                ),
                new Update().set(
                        "nextRetryAt",
                        Instant.now().minusSeconds(60)
                ),
                OrderNotificationOutbox.class
        );

        // 現在應該可以成功領取
        OrderNotificationOutbox claimed =
                claimService.claim("order001");

        assertNotNull(claimed);
        assertEquals("processing", claimed.getStatus());
        assertEquals(1, claimed.getAttempts());
    }

    // 測試 3：兩個執行緒同時領取，只能一個成功
    @Test
    void concurrentClaimsShouldHaveOnlyOneWinner()
            throws Exception {

        insertPendingEvent();

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch startSignal =
                new CountDownLatch(1);

        try {

            Future<OrderNotificationOutbox> first =
                    executor.submit(() -> {
                        startSignal.await();
                        return claimService.claim("order001");
                    });

            Future<OrderNotificationOutbox> second =
                    executor.submit(() -> {
                        startSignal.await();
                        return claimService.claim("order001");
                    });

            // 同時開始
            startSignal.countDown();

            OrderNotificationOutbox firstResult =
                    first.get(15, TimeUnit.SECONDS);

            OrderNotificationOutbox secondResult =
                    second.get(15, TimeUnit.SECONDS);

            int successCount = 0;

            if (firstResult != null) {
                successCount++;
            }

            if (secondResult != null) {
                successCount++;
            }

            // 只有一個執行緒應領取成功
            assertEquals(1, successCount);

            // 確認資料庫只記錄一次領取
            OrderNotificationOutbox saved = findEvent();

            assertNotNull(saved);
            assertEquals("processing", saved.getStatus());
            assertEquals(1, saved.getAttempts());

        } finally {

            startSignal.countDown();

            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            15,
                            TimeUnit.SECONDS
                    ),
                    "測試工作執行緒未正常結束"
            );
        }
    }
}
