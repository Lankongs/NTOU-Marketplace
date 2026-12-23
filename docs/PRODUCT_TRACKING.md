# 商品追蹤與追蹤清單

商品詳情頁可追蹤、取消追蹤，重新整理時由後端還原狀態。
個人頁 → 我的追蹤清單（也可直接開啟 selfPage.html?view=tracking）。
GET /api/me/follows 依登入會員查詢，由新到舊回傳 productId、createdAt、product。
product 是最新商品摘要，下架或刪除時為 null，仍可取消追蹤。
未包含出價後自動追蹤或通知。

## 資料流程

`cardInfo.js` → `productTracking.js` → API → `ProductFollowController`
→ `ProductFollowService` → `ProductFollowRepository` → MongoDB。

所有 API 皆須登入，PUT / DELETE 也需要既有 CSRF token。
會員 ID 一律取自登入 Session，前端只提供商品 ID。

| 方法 | 路徑 | 回傳 |
| --- | --- | --- |
| GET | `/api/products/{productId}/follow` | `{"following": true/false}` |
| PUT | `/api/products/{productId}/follow` | `{"following": true}` |
| DELETE | `/api/products/{productId}/follow` | `{"following": false}` |

GET / PUT 對不存在的商品回傳 404；DELETE 允許清除已刪除商品的追蹤關係。
商品狀態不限制追蹤，本階段也未禁止追蹤自己的商品。
PUT / DELETE 可重複呼叫。MongoDB `product_follows` 以 `會員ID:商品ID` 作為
`_id`，使用資料庫內建唯一索引避免並行請求重複新增，欄位包含
`memberId`、`productId`、`createdAt`。

## 手動驗收

1. 重啟 Spring Boot，使新增後端程式與前端資源生效。
2. 帳號 A 登入後進入商品詳情頁，點擊追蹤，確認愛心變紅。
3. 重新整理、離開後再回來，仍應為已追蹤。
4. 帳號 B 查看同商品，應保持未追蹤，B 的操作不影響 A。
5. A 取消後重新整理，應為未追蹤；Compass 中 A 的關係已移除。
6. 使用瀏覽器 Network 面板模擬離線，按鈕不應假裝儲存成功。
7. 未登入可看商品，但按追蹤會提示登入。

Compass 必須連到後端實際使用的資料庫，才能看到 `product_follows`。

## 自動化驗證

- 前端：`node --experimental-vm-modules --test frontend/tests/productTracking.test.mjs`
- 在 backend 執行：`mvnw.cmd "-Dtest=ProductFollowServiceTest,ProductFollowSecurityTest" test`
- MongoDB 整合測試：設定 `TEST_MONGODB_URI` 指向獨立測試伺服器後，
  執行 `mvnw.cmd "-Dtest=ProductFollowMongoTest" test`。
  會建立隨機名稱的測試資料庫，完成後刪除該測試資料庫。

第一階段驗證通過：前端 6 項、後端邏輯／安全 9 項、MongoDB 整合 1 項。
MongoDB 測試使用暫存伺服器 127.0.0.1:27019，含 16 個並行追蹤請求；
未執行完整專案測試或瀏覽器人工驗收。
