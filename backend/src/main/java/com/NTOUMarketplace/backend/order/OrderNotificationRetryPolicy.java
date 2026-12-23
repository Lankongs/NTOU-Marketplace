
package com.NTOUMarketplace.backend.order;

import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Component;

// 負責計算訂單通知失敗後的重試規則
@Component
public class OrderNotificationRetryPolicy {

    // 最多重試 3 次，加上第一次送出，共 4 次
    public static final int MAX_RETRIES = 3;

    // 根據已失敗的次數，判斷是否還能重試
    public boolean canRetry(int failedAttempts) {

        if (failedAttempts < 0) {
            throw new IllegalArgumentException(
                    "失敗次數不可小於零");
        }

        // 第 1、2、3 次失敗後，都可以再次嘗試
        // 第 4 次失敗後，停止重試
        return failedAttempts <= MAX_RETRIES;
    }

    // 計算下一次重試前需要等待多久
    public Duration getRetryDelay(int failedAttempts) {

        // 只有第 1～3 次失敗後可以安排重試
        if (failedAttempts < 1
                || failedAttempts > MAX_RETRIES) {

            throw new IllegalArgumentException(
                    "目前失敗次數不允許安排重試");
        }

        // 第一次失敗：30 秒
        // 第二次失敗：60 秒
        // 第三次失敗：120 秒
        long seconds = 30L * (1L << (failedAttempts - 1));

        return Duration.ofSeconds(seconds);
    }

    // 根據失敗時間，計算下次可重試時間
    public Instant calculateNextRetryAt(
            int failedAttempts,
            Instant failedAt) {

        if (failedAt == null) {
            throw new IllegalArgumentException(
                    "失敗時間不可為空");
        }

        return failedAt.plus(
                getRetryDelay(failedAttempts)
        );
    }

    // 第 4 次失敗後，不再允許重試
    public boolean shouldStopRetry(int failedAttempts) {

        if (failedAttempts < 0) {
            throw new IllegalArgumentException(
                    "失敗次數不可小於零");
        }

        return failedAttempts > MAX_RETRIES;
    }
}
