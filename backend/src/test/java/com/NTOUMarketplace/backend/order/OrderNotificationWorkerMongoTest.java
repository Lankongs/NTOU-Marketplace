
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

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

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class OrderNotificationWorkerMongoTest {

    private static final String TEST_CLUSTER =
            "ntou-test-cluster.nwtvlsm.mongodb.net";

    private static final String TEST_USER =
            "ntou_order_test_user";

    private static final String ORDER_ID =
            "worker-order-001";

    private static final Long SELLER_ID = 200L;

    private MongoClient mongoClient;
    private MongoTemplate mongoTemplate;

    private NotificationRepository notificationRepository;
    private OrderNotificationScheduledWorker worker;

    private String databaseName;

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

        // 嚴格限制測試使用的 Cluster 與資料庫帳號
        if (!connectionString.isSrvProtocol()
                || !connectionString.getHosts()
                        .equals(List.of(TEST_CLUSTER))
                || !TEST_USER.equals(
                        connectionString.getUsername())) {

            throw new IllegalStateException(
                    "禁止連接團隊資料庫，請使用獨立測試 Cluster"
            );
        }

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

        // 建立測試專用 Collection
        mongoTemplate.createCollection(
                "order_notification_outbox"
        );

        mongoTemplate.createCollection(
                "notifications"
        );

        // NotificationRepository 使用 Mockito 替身，
        // 但 insert 和 findById 都交給真正的 MongoDB。
        notificationRepository =
                mock(NotificationRepository.class);

        when(notificationRepository.findById(
                anyString()
        )).thenAnswer(invocation -> {

            String id = invocation.getArgument(0);

            Notification notification =
                    mongoTemplate.findById(
                            id,
                            Notification.class
                    );

            return Optional.ofNullable(notification);
        });

        when(notificationRepository.insert(
                any(Notification.class)
        )).thenAnswer(invocation -> {

            Notification notification =
                    invocation.getArgument(0);

            return mongoTemplate.insert(notification);
        });

        NotificationService notificationService =
                new NotificationService(
                        notificationRepository
                );

        OrderNotificationSender sender =
                new OrderNotificationSenderImpl(
                        notificationService
                );

        OrderNotificationClaimService claimService =
                new OrderNotificationClaimService(
                        mongoTemplate
                );

        OrderNotificationRecoveryService recoveryService =
                new OrderNotificationRecoveryService(
                        mongoTemplate
                );

        // RetryPolicy 只替換策略計算，
        // 實際狀態更新仍由真正的 CompletionService 執行。
        OrderNotificationRetryPolicy retryPolicy =
                mock(OrderNotificationRetryPolicy.class);

        when(retryPolicy.canRetry(anyInt()))
                .thenAnswer(invocation -> {
                    int attempts = invocation.getArgument(0);
                    return attempts < 4;
                });

        when(retryPolicy.calculateNextRetryAt(
                anyInt(),
                any(Instant.class)
        )).thenAnswer(invocation -> {
            Instant now = invocation.getArgument(1);
            return now.plusSeconds(30);
        });

        OrderNotificationClaimCompletionService
                completionService =
                new OrderNotificationClaimCompletionService(
                        mongoTemplate,
                        retryPolicy
                );

        OrderNotificationDispatcher dispatcher =
                new OrderNotificationDispatcher(
                        claimService,
                        recoveryService,
                        sender,
                        completionService
                );

        // 不啟用 @Scheduled，由測試手動執行
        worker = new OrderNotificationScheduledWorker(
                mongoTemplate,
                dispatcher
        );
    }

    // 建立真正的 pending Outbox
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

    // 讀取真正的 Outbox
    private Document getSavedOutbox() {

        Document document =
                mongoTemplate.getCollection(
                        "order_notification_outbox"
                ).find(
                        new Document("_id", ORDER_ID)
                ).first();

        assertNotNull(document);

        return document;
    }

    // 讀取真正的通知
    private Document getSavedNotification() {

        Document document =
                mongoTemplate.getCollection(
                        "notifications"
                ).find(
                        new Document(
                                "_id",
                                "order-placed:" + ORDER_ID
                        )
                ).first();

        assertNotNull(document);

        return document;
    }

    // 計算目前測試資料庫的通知總數
    private long countNotifications() {

        return mongoTemplate.getCollection(
                "notifications"
        ).countDocuments();
    }

    // ==========================================
    // 測試 1：正常派送並儲存 ORDER 通知
    // ==========================================

    @Test
    void shouldDispatchAndSaveNotification() {

        insertPendingEvent();

        worker.dispatchPendingNotifications();

        Document outbox = getSavedOutbox();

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

        Document notification =
                getSavedNotification();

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
                SELLER_ID.longValue(),
                ((Number) notification.get("recipientId"))
                        .longValue()
        );

        assertEquals(
                1L,
                countNotifications()
        );
    }

    // ==========================================
    // 測試 2：重複執行 Worker 不會重複通知
    // ==========================================

    @Test
    void shouldNotCreateDuplicateNotifications() {

        insertPendingEvent();

        worker.dispatchPendingNotifications();

        Document firstNotification =
                getSavedNotification();

        Object firstCreatedAt =
                firstNotification.get("createdAt");

        // 再執行一次
        worker.dispatchPendingNotifications();

        assertEquals(
                1L,
                countNotifications()
        );

        assertEquals(
                "sent",
                getSavedOutbox().getString("status")
        );

        assertEquals(
                1,
                getSavedOutbox().getInteger("attempts")
        );

        assertEquals(
                firstCreatedAt,
                getSavedNotification().get("createdAt")
        );
    }

    // ==========================================
    // 測試 3：失敗後能依重試規則重新派送
    // ==========================================

    @Test
    void shouldRetryAfterFirstFailure() {

        insertPendingEvent();

        // 第一次通知寫入故意失敗
        AtomicBoolean failFirst =
                new AtomicBoolean(true);

        doAnswer(invocation -> {

            if (failFirst.getAndSet(false)) {
                throw new IllegalStateException(
                        "模擬第一次通知寫入失敗"
                );
            }

            Notification notification =
                    invocation.getArgument(0);

            return mongoTemplate.insert(notification);
        }).when(notificationRepository).insert(
                any(Notification.class)
        );

        // Worker 本身會記錄派送錯誤，
        // 不會把單筆例外拋出。
        worker.dispatchPendingNotifications();

        Document failedAttempt =
                getSavedOutbox();

        assertEquals(
                "pending",
                failedAttempt.getString("status")
        );

        assertEquals(
                1,
                failedAttempt.getInteger("attempts")
        );

        assertNotNull(
                failedAttempt.get("nextRetryAt")
        );

        assertEquals(
                0L,
                countNotifications()
        );

        // 尚未到重試時間，不應再次派送
        worker.dispatchPendingNotifications();

        assertEquals(
                1,
                getSavedOutbox().getInteger("attempts")
        );

        // 只調整這筆測試事件的重試時間，
        // 模擬 30 秒已經過去。
        Query query = Query.query(
                Criteria.where("_id").is(ORDER_ID)
        );

        Update update = new Update()
                .set(
                        "nextRetryAt",
                        Instant.now().minusSeconds(1)
                );

        mongoTemplate.updateFirst(
                query,
                update,
                OrderNotificationOutbox.class
        );

        // 第二次派送應該成功
        worker.dispatchPendingNotifications();

        Document completed =
                getSavedOutbox();

        assertEquals(
                "sent",
                completed.getString("status")
        );

        assertEquals(
                2,
                completed.getInteger("attempts")
        );

        assertNotNull(
                completed.get("sentAt")
        );

        assertEquals(
                "ORDER",
                getSavedNotification()
                        .getString("targetType")
        );

        assertEquals(
                1L,
                countNotifications()
        );
    }

    // ==========================================
    // 清理本次測試建立的獨立資料庫
    // ==========================================

    @AfterEach
    void tearDown() {

        if (mongoClient == null) {
            return;
        }

        try {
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
