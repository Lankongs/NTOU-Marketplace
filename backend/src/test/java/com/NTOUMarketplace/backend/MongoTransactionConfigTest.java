
package com.NTOUMarketplace.backend;

import org.junit.jupiter.api.Test;

import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.MongoTransactionManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class MongoTransactionConfigTest {

    // 測試設定類別能建立 MongoDB 交易管理器
    @Test
    void shouldCreateMongoTransactionManager() {

        // 模擬資料庫工廠，不連接真正 MongoDB
        MongoDatabaseFactory databaseFactory =
                mock(MongoDatabaseFactory.class);

        // 建立設定類別
        MongoTransactionConfig config =
                new MongoTransactionConfig();

        // 呼叫設定方法，取得交易管理器
        MongoTransactionManager manager =
                config.mongoTransactionManager(databaseFactory);

        // 確認交易管理器建立成功
        assertNotNull(manager);

        // 確認物件類型正確
        assertInstanceOf(MongoTransactionManager.class, manager);
    }
}
