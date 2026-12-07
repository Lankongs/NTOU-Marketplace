
package com.NTOUMarketplace.backend.order;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;

// 負責讀取及儲存訂單通知事件
public interface OrderNotificationOutboxRepository
        extends MongoRepository<OrderNotificationOutbox, String> {

    // 查詢等待通知的事件
    List<OrderNotificationOutbox> findByStatusOrderByCreatedAtAsc(
            String status);
}
