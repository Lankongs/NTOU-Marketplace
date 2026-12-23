package com.NTOUMarketplace.backend.message;

import org.springframework.data.mongodb.repository.MongoRepository;

// 使用唯一訊息 ID，重試時不覆寫既有訊息或已讀時間
public interface MessageRepository extends MongoRepository<Message, String> {}
