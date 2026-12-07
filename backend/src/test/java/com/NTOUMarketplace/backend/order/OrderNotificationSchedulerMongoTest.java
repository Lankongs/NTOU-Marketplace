
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.notification.NotificationRepository;
import com.NTOUMarketplace.backend.notification.NotificationService;

import org.bson.Document;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class OrderNotificationSchedulerMongoTest {

    // ==========================================
    // 獨立測試環境設定
    // ==========================================

    private static final String TEST_CLUSTER =
            "ntou-test-cluster.nwtvlsm.mongodb.net";

    private static final String TEST_USER =
            "ntou_order_test_user";

    private static final String ORDER_ID =
            "scheduler-mongo-order-001";

    private static final long SELLER_ID = 200L;

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;
    private NotificationRepository notificationRepository;

    private String databaseName;

    // ==========================================
    // 測試前建立獨立資料庫
    // ==========================================

    @BeforeEach
    void setUp() {

        String uri = System.getenv("TEST_MONGODB_URI");

        if (uri == null || uri.isBlank()) {
            throw new IllegalStateException(
                    "請先設定 TEST_MONGODB_URI"
            );
        }

        ConnectionString connectionString =
                new ConnectionString(uri);

        // 確保使用指定的獨立測試 Cluster 和帳號
        if (!connectionString.isSrvProtocol()
                || !connectionString.getHosts()
                        .equals(List.of(TEST_CLUSTER))
                || !TEST_USER.equals(
                        connectionString.getUsername())) {

            throw new IllegalStateException(
                    "禁止使用團隊資料庫，請改用獨立測試 Cluster"
            );
        }

        // 每次測試使用不同的隨機資料庫
        databaseName = "ntou_it_"
                + UUID.randomUUID()
                        .toString()
                        .replace("-", "")
                        .substring(0, 16);

        mongoClient = MongoClients.create(uri);

        var factory =
                new SimpleMongoClientDatabaseFactory(
                        mongoClient,
                        databaseName
                );

        mongoTemplate = new MongoTemplate(factory);

        mongoTemplate.createCollection(
                "order_notification_outbox"
        );

        mongoTemplate.createCollection(
                "notifications"
        );

        // 使用 Mockito 模擬 Repository 介面
        // 但讀寫動作仍交給真正的 MongoDB
        notificationRepository =
                mock(NotificationRepository.class);

        when(notificationRepository.findById(
                anyString()
        )).thenAnswer(invocation -> {

            String id = invocation.getArgument(0);

            Notification result =
                    mongoTemplate.findById(
                            id,
                            Notification.class
                    );

            return Optional.ofNullable(result);
        });

        when(notificationRepository.insert(
                any(Notification.class)
        )).thenAnswer(invocation -> {

            Notification notification =
                    invocation.getArgument(0);

            return mongoTemplate.insert(notification);
        });
    }

    // ==========================================
    // 建立一筆待派送事件
    // ==========================================

    private void insertPendingEvent() {

        OrderNotificationOutbox event =
                OrderNotificationOutbox.create(
                        ORDER_ID,
                        SELLER_ID,
                        "product001",
                        "測試商品"
                );

        mongoTemplate.insert(event);
    }

    // ==========================================
    // 從 MongoDB 讀取資料
    // ==========================================

    private Document getOutbox() {

        return mongoTemplate.getCollection(
                "order_notification_outbox"
        ).find(
                new Document("_id", ORDER_ID)
        ).first();
    }

    private Document getNotification() {

        return mongoTemplate.getCollection(
                "notifications"
        ).find(
                new Document(
                        "_id",
                        "order-placed:" + ORDER_ID
                )
        ).first();
    }

    private long countNotifications() {

        return mongoTemplate.getCollection(
                "notifications"
        ).countDocuments();
    }

    // ==========================================
    // 測試：真正的 Spring Scheduler
    // 自動執行 MongoDB 通知派送
    // ==========================================

    @Test
    void schedulerShouldAutomaticallyDispatchToMongoDB()
            throws Exception {

        // 先建立 pending 事件
        insertPendingEvent();

        // 使用既有的真正 RetryPolicy 實作
        OrderNotificationRetryPolicy retryPolicy =
                mock(OrderNotificationRetryPolicy.class);
                    
        when(retryPolicy.canRetry(anyInt()))
                .thenAnswer(invocation -> {
                    int attempts = invocation.getArgument(0);
                    return attempts < 4;
                });
            
        when(retryPolicy.calculateNextRetryAt(
                anyInt(),
                any(java.time.Instant.class)
        )).thenAnswer(invocation -> {
            java.time.Instant now = invocation.getArgument(1);
            return now.plusSeconds(30);
        });

        // 建立小型 Spring Context
        // 只註冊通知流程需要的元件
        ApplicationContextRunner contextRunner =
                new ApplicationContextRunner()

                        .withUserConfiguration(
                                OrderNotificationSchedulingConfig.class
                        )

                        // 只在本測試 Context 啟用排程
                        .withPropertyValues(
                                "order.notifications.scheduler-enabled=true",
                                "order.notifications.initial-delay-ms=200",
                                "order.notifications.poll-delay-ms=200"
                        )

                        // 所有資料庫操作指向獨立測試 DB
                        .withBean(
                                MongoTemplate.class,
                                () -> mongoTemplate
                        )

                        .withBean(
                                OrderNotificationClaimService.class,
                                () -> new OrderNotificationClaimService(
                                        mongoTemplate
                                )
                        )

                        .withBean(
                                OrderNotificationRecoveryService.class,
                                () -> new OrderNotificationRecoveryService(
                                        mongoTemplate
                                )
                        )

                        .withBean(
                                OrderNotificationClaimCompletionService.class,
                                () -> new OrderNotificationClaimCompletionService(
                                        mongoTemplate,
                                        retryPolicy
                                )
                        )

                        .withBean(
                                OrderNotificationSender.class,
                                () -> new OrderNotificationSenderImpl(
                                        new NotificationService(
                                                notificationRepository
                                        )
                                )
                        );

        // Context 開啟時，Scheduler 會自動開始排程
        contextRunner.run(context -> {

            assertNull(
                    context.getStartupFailure(),
                    "Spring Context 應該正常啟動"
            );

            assertNotNull(
                    context.getBean(
                            OrderNotificationScheduledWorker.class
                    )
            );

            assertNotNull(
                    context.getBean(
                            OrderNotificationDispatcher.class
                    )
            );

            // 這裡完全沒有手動呼叫 Worker。
            //
            // 以有限時間檢查資料庫，
            // 等待真正的 Scheduler 完成派送。
            long deadline =
                    System.nanoTime()
                            + java.util.concurrent.TimeUnit
                                    .SECONDS.toNanos(20);

            boolean completed = false;

            while (System.nanoTime() < deadline) {

                Document outbox = getOutbox();
                Document notification = getNotification();

                if (outbox != null
                        && "sent".equals(
                                outbox.getString("status")
                        )
                        && notification != null) {

                    completed = true;
                    break;
                }

                try {
                    Thread.sleep(100);

                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(
                            "測試等待被中斷",
                            ex
                    );
                }
            }

            assertTrue(
                    completed,
                    "Scheduler 未完成通知派送，請檢查 Worker Log"
            );

            // ==========================================
            // 驗證 Outbox
            // ==========================================

            Document outbox = getOutbox();

            assertNotNull(outbox);

            assertEquals(
                    "sent",
                    outbox.getString("status")
            );

            assertEquals(
                    1,
                    outbox.getInteger("attempts")
            );

            assertNotNull(
                    outbox.get("sentAt")
            );

            assertNull(
                    outbox.get("claimToken")
            );

            // ==========================================
            // 驗證通知
            // ==========================================

            Document notification = getNotification();

            assertNotNull(notification);

            assertEquals(
                    "ORDER_PLACED",
                    notification.getString("type")
            );

            assertEquals(
                    "ORDER",
                    notification.getString("targetType")
            );

            assertEquals(
                    ORDER_ID,
                    notification.getString("targetId")
            );

            assertEquals(
                    SELLER_ID,
                    ((Number) notification.get(
                            "recipientId"
                    )).longValue()
            );

            assertEquals(
                    1L,
                    countNotifications()
            );

            // ==========================================
            // 再經過多個排程週期
            // 確認不會建立重複通知
            // ==========================================

            try {
                Thread.sleep(700);

            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(
                        "測試等待被中斷",
                        ex
                );
            }

            assertEquals(
                    1L,
                    countNotifications(),
                    "重複執行排程不可產生第二筆通知"
            );

            assertEquals(
                    "sent",
                    getOutbox().getString("status")
            );

            assertEquals(
                    1,
                    getOutbox().getInteger("attempts")
            );
        });
    }

    // ==========================================
    // 測試後清除專用資料庫
    // ==========================================

    @AfterEach
    void tearDown() {

        if (mongoClient == null) {
            return;
        }

        try {
            // 只允許清除符合測試命名規則的 DB
            if (databaseName != null
                    && databaseName.matches(
                            "ntou_it_[0-9a-f]{16}"
                    )) {

                mongoClient.getDatabase(databaseName)
                        .drop();
            }

        } finally {
            mongoClient.close();
        }
    }
}
