
package com.NTOUMarketplace.backend;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.MongoTransactionManager;

// 設定 MongoDB 的交易管理功能
@Configuration
@EnableTransactionManagement
public class MongoTransactionConfig {

    // 建立 MongoDB Transaction Manager
    // 讓 Spring 可以控制交易的開始、提交與回滾
    @Bean
    public MongoTransactionManager mongoTransactionManager(
            MongoDatabaseFactory databaseFactory) {

        return new MongoTransactionManager(databaseFactory);
    }
}
