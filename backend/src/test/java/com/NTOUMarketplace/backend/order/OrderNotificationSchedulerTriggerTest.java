
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import org.springframework.context.annotation.Bean;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class OrderNotificationSchedulerTriggerTest {

    private static final String ORDER_ID = "scheduler-test-order";

    // 建立小型 Spring Context
    // 不啟動完整後端，不連接真實 MongoDB
    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            MockDependencies.class,
                            OrderNotificationSchedulingConfig.class
                    );

    @TestConfiguration(proxyBeanMethods = false)
    static class MockDependencies {

        // 用來確認非同步排程真的有執行
        @Bean
        CountDownLatch dispatchLatch() {
            return new CountDownLatch(1);
        }

        // 建立一筆已領取的模擬通知
        @Bean
        OrderNotificationOutbox testEvent() {

            OrderNotificationOutbox event =
                    mock(OrderNotificationOutbox.class);

            when(event.getId())
                    .thenReturn(ORDER_ID);

            when(event.getOrderId())
                    .thenReturn(ORDER_ID);

            when(event.getStatus())
                    .thenReturn("processing");

            when(event.getClaimToken())
                    .thenReturn("scheduler-test-token");

            return event;
        }

        // 模擬 MongoDB 查詢到通知事件
        @Bean
        MongoTemplate mongoTemplate(
                OrderNotificationOutbox testEvent) {

            MongoTemplate template =
                    mock(MongoTemplate.class);

            when(template.find(
                    any(Query.class),
                    eq(OrderNotificationOutbox.class)
            )).thenReturn(List.of(testEvent));

            return template;
        }

        // 模擬 ClaimService 成功領取通知
        @Bean
        OrderNotificationClaimService claimService(
                OrderNotificationOutbox testEvent) {

            OrderNotificationClaimService service =
                    mock(OrderNotificationClaimService.class);

            when(service.claim(ORDER_ID))
                    .thenReturn(testEvent);

            return service;
        }

        @Bean
        OrderNotificationRecoveryService recoveryService() {

            return mock(
                    OrderNotificationRecoveryService.class
            );
        }

        // Sender 被呼叫時，通知測試主執行緒
        @Bean
        OrderNotificationSender sender(
                CountDownLatch dispatchLatch) {

            OrderNotificationSender sender =
                    mock(OrderNotificationSender.class);

            doAnswer(invocation -> {

                dispatchLatch.countDown();

                return null;

            }).when(sender).send(
                    any(OrderNotificationOutbox.class)
            );

            return sender;
        }

        // 模擬 Outbox 已成功更新成 sent
        @Bean
        OrderNotificationClaimCompletionService
                completionService() {

            OrderNotificationClaimCompletionService service =
                    mock(
                            OrderNotificationClaimCompletionService.class
                    );

            when(service.markSent(
                    ORDER_ID,
                    "scheduler-test-token"
            )).thenReturn(true);

            return service;
        }
    }

    @Test
    void committedOrdersDispatchWithoutWaitingForScheduler() {
        contextRunner.withPropertyValues(
                "order.notifications.scheduler-enabled=true",
                "order.notifications.initial-delay-ms=60000"
        ).run(context -> {
            assertNull(context.getStartupFailure());
            context.publishEvent(new OrderNotificationFastDispatcher.OrdersCommitted(List.of(ORDER_ID)));

            assertTrue(context.getBean(CountDownLatch.class).await(2, TimeUnit.SECONDS));
            verify(context.getBean(MongoTemplate.class), never()).find(
                    any(Query.class), eq(OrderNotificationOutbox.class));
        });
    }

    // ==========================================
    // 測試：Spring 排程器真的會自動觸發 Worker
    // ==========================================

    @Test
    void schedulerShouldAutomaticallyDispatchNotification() {

        contextRunner
                .withPropertyValues(

                        // 只有測試環境才啟用
                        "order.notifications.scheduler-enabled=true",

                        // 100 毫秒後首次執行
                        "order.notifications.initial-delay-ms=100",

                        // 避免測試期間重複執行
                        "order.notifications.poll-delay-ms=60000"

                )
                .run(context -> {

                    // 確認 Spring Context 啟動成功
                    assertNull(
                            context.getStartupFailure()
                    );

                    // 確認 Worker 和 Dispatcher 已建立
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

                    // 重點：
                    // 不手動呼叫 Worker。
                    // 等待 Spring 排程器自動呼叫 Sender。
                    CountDownLatch latch =
                            context.getBean(CountDownLatch.class);

                    boolean triggered =
                            assertDoesNotThrow(
                                    () -> latch.await(
                                            5,
                                            TimeUnit.SECONDS
                                    )
                            );

                    assertTrue(
                            triggered,
                            "Spring Scheduler 沒有在測試時間內觸發通知派送"
                    );

                    // 確認 Worker 真的查詢過待派送通知
                    MongoTemplate template =
                            context.getBean(MongoTemplate.class);

                    verify(
                            template,
                            atLeastOnce()
                    ).find(
                            any(Query.class),
                            eq(OrderNotificationOutbox.class)
                    );

                    // 確認正確的訂單被領取
                    verify(
                            context.getBean(
                                    OrderNotificationClaimService.class
                            ),
                            times(1)
                    ).claim(ORDER_ID);

                    // 確認 Sender 收到測試通知
                    verify(
                            context.getBean(
                                    OrderNotificationSender.class
                            ),
                            times(1)
                    ).send(
                            any(OrderNotificationOutbox.class)
                    );
                });
    }
}
