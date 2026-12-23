
package com.NTOUMarketplace.backend.order;

import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.TestConfiguration;

import org.springframework.context.annotation.Bean;

import org.springframework.data.mongodb.core.MongoTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

public class OrderNotificationSchedulingConfigTest {

    // 只建立小型 Spring 測試環境，
    // 不啟動整個後端，也不連接 MongoDB。
    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            MockDependencies.class,
                            OrderNotificationSchedulingConfig.class
                    );

    // ==========================================
    // 建立測試所需的假元件
    // ==========================================

    @TestConfiguration(proxyBeanMethods = false)
    static class MockDependencies {

        @Bean
        MongoTemplate mongoTemplate() {
            return mock(MongoTemplate.class);
        }

        @Bean
        OrderNotificationClaimService claimService() {
            return mock(OrderNotificationClaimService.class);
        }

        @Bean
        OrderNotificationRecoveryService recoveryService() {
            return mock(OrderNotificationRecoveryService.class);
        }

        @Bean
        OrderNotificationSender sender() {
            return mock(OrderNotificationSender.class);
        }

        @Bean
        OrderNotificationClaimCompletionService
                completionService() {

            return mock(
                    OrderNotificationClaimCompletionService.class
            );
        }
    }

    // ==========================================
    // 測試 1：沒有設定時，排程預設關閉
    // ==========================================

    @Test
    void schedulerShouldBeDisabledByDefault() {

        contextRunner.run(context -> {

            assertNull(
                    context.getStartupFailure()
            );

            assertFalse(
                    context.containsBean(
                            "orderNotificationDispatcher"
                    )
            );

            assertFalse(
                    context.containsBean(
                            "orderNotificationScheduledWorker"
                    )
            );
        });
    }

    // ==========================================
    // 測試 2：設定 false 時不能啟動排程
    // ==========================================

    @Test
    void schedulerShouldBeDisabledWhenFalse() {

        contextRunner
                .withPropertyValues(
                        "order.notifications.scheduler-enabled=false"
                )
                .run(context -> {

                    assertNull(
                            context.getStartupFailure()
                    );

                    assertFalse(
                            context.containsBean(
                                    "orderNotificationDispatcher"
                            )
                    );

                    assertFalse(
                            context.containsBean(
                                    "orderNotificationScheduledWorker"
                            )
                    );
                });
    }

    // ==========================================
    // 測試 3：設定 true 時建立派送元件
    // ==========================================

    @Test
    void schedulerShouldCreateBeansWhenEnabled() {

        contextRunner
                .withPropertyValues(
                        "order.notifications.scheduler-enabled=true",

                        // 避免測試期間真的觸發排程
                        "order.notifications.initial-delay-ms=3600000",

                        "order.notifications.poll-delay-ms=3600000"
                )
                .run(context -> {

                    assertNull(
                            context.getStartupFailure()
                    );

                    assertTrue(
                            context.containsBean(
                                    "orderNotificationDispatcher"
                            )
                    );

                    assertTrue(
                            context.containsBean(
                                    "orderNotificationScheduledWorker"
                            )
                    );

                    assertNotNull(
                            context.getBean(
                                    OrderNotificationDispatcher.class
                            )
                    );

                    assertNotNull(
                            context.getBean(
                                    OrderNotificationScheduledWorker.class
                            )
                    );

                    // 確認 Spring 已成功建立 Worker
                    // 並且沒有執行真正的通知查詢
                    verify(
                            context.getBean(MongoTemplate.class),
                            never()
                    ).find(
                            any(org.springframework.data.mongodb.core.query.Query.class),
                            eq(OrderNotificationOutbox.class)
                    );
                });
    }
}
