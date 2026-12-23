
package com.NTOUMarketplace.backend;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.ConnectionString;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class MongoTransactionEnvironmentTest {

    // 確認目前 MongoDB 的部署類型
    // 只執行 hello 指令，不新增或修改資料
    @Test
    void checkMongoTransactionEnvironment() {

        // 取得 Windows 環境變數中的連線字串
        String uri = System.getenv("MONGODB_URI");

        assertNotNull(uri, "找不到 MONGODB_URI 環境變數");
        assertFalse(uri.isBlank(), "MONGODB_URI 不可為空");

        // 解析連線設定，不輸出帳號或密碼
        ConnectionString connection = new ConnectionString(uri);

        String databaseName = connection.getDatabase();

        // 建立 MongoDB 連線
        try (MongoClient client = MongoClients.create(uri)) {

            MongoDatabase admin = client.getDatabase("admin");

            // hello 是讀取伺服器資訊的指令
            Document result = admin.runCommand(
                    new Document("hello", 1)
            );

            // 讀取 Replica Set 名稱
            String replicaSetName = result.getString("setName");

            // mongos 路由器會回報 msg = isdbgrid
            String message = result.getString("msg");

            System.out.println("========== MongoDB 環境檢查 ==========");
            System.out.println("資料庫名稱：" + databaseName);

            if ("isdbgrid".equals(message)) {

                System.out.println("部署類型：Sharded Cluster");
                System.out.println("伺服器類型支援多文件交易");

            } else if (replicaSetName != null) {

                System.out.println("部署類型：Replica Set");
                System.out.println("Replica Set 名稱：" + replicaSetName);
                System.out.println("伺服器類型支援多文件交易");

            } else {

                System.out.println("部署類型：Standalone 或無法確認");
                System.out.println("不能直接假設支援多文件交易");
            }

            System.out.println("======================================");

            // 確認 MongoDB 成功回應 hello 指令
            assertEquals(
                    1.0,
                    ((Number) result.get("ok")).doubleValue()
            );
        }
    }
}
