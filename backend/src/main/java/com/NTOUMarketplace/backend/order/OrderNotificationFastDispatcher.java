package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;

public class OrderNotificationFastDispatcher {
    private static final Logger log = LoggerFactory.getLogger(OrderNotificationFastDispatcher.class);

    public record OrdersCommitted(List<String> orderIds) {}

    private final OrderNotificationDispatcher dispatcher;
    private final Executor executor;

    public OrderNotificationFastDispatcher(OrderNotificationDispatcher dispatcher, Executor executor) {
        this.dispatcher = dispatcher;
        this.executor = executor;
    }

    @EventListener
    public void dispatchCommittedOrders(OrdersCommitted event) {
        for (String orderId : event.orderIds()) {
            try {
                executor.execute(() -> dispatch(orderId));
            } catch (RejectedExecutionException ex) {
                log.warn("即時通知佇列已滿，交由排程處理，orderId={}", orderId);
            }
        }
    }

    private void dispatch(String orderId) {
        try {
            dispatcher.dispatchOne(orderId);
        } catch (RuntimeException ex) {
            log.warn("即時通知派送失敗，orderId={}", orderId, ex);
        }
    }
}
