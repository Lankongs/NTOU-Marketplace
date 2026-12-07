
package com.NTOUMarketplace.backend.order;

import org.springframework.data.mongodb.repository.MongoRepository;

// 負責讀取及儲存結帳提交紀錄
public interface OrderSubmissionRepository
        extends MongoRepository<OrderSubmission, String> {
}
