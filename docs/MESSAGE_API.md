# NTOU Marketplace — 聊天室 API 規格

> 適用於目前 `message` 模組。已提供一對一文字聊天、歷史紀錄、未讀提醒、商品及訂單入口與聊天通知。

## 1. API 概覽

同一組會員共用一個對話，無須先下單。商品僅為選填的訊息關聯，不影響對話分組；開啟空白對話不會新增資料或自動傳送訊息。

| Method | URL | 用途 | 成功回應 |
| --- | --- | --- | --- |
| GET | `/api/messages/conversations` | 聊天清單 | 200 |
| GET | `/api/messages/with/{peerId}` | 歷史、增量訊息 | 200 |
| POST | `/api/messages/with/{peerId}` | 傳送訊息 | 201；相同請求重試為 200 |
| GET | `/api/messages/unread` | 未讀總數與各對話統計 | 200 |
| PATCH | `/api/messages/with/{peerId}/read` | 標記指定收件訊息已讀 | 204，無本文 |
| GET | `/api/messages/context/product/{productId}` | 取得商品賣家聊天對象 | 200 |
| GET | `/api/messages/context/order/{orderId}` | 取得訂單另一方聊天對象 | 200 |

## 2. 登入、權限與錯誤處理

所有 API 需要有效 Session。後端依 Authentication 帳號查出實際會員 ID，前端不能指定傳送者或查詢他人的聊天資料。會員 ID 必須大於零，不允許自己與自己聊天。POST、PATCH 需先取得 `GET /api/auth/csrf` 的 `headerName` 與 `token`，以相應標頭送出 JSON。

| HTTP 狀態碼 | 說明 |
| --- | --- |
| 200 / 201 / 204 | 成功；無資料時回傳空清單，204 不解析 JSON |
| 400 | 無效會員 ID、自我聊天、UUID、訊息內容、分頁或已讀 ID 格式有誤 |
| 401 | 未登入、Session 失效或登入會員已不存在 |
| 403 | 寫入請求缺少或使用無效 CSRF；未登入的寫入也可能先被 CSRF 拒絕 |
| 404 | 對象、可見商品／訂單不存在，或已讀 ID 不屬於自己的收件訊息 |
| 409 | 同一 clientMessageId 被用於不同對象、內容或商品 |
| 503 | 聊天資料存取或交易暫時失敗，可沿用原 UUID 重試 |

聊天室專用錯誤本文為 `{"message":"訊息不可空白，且不可超過 2000 字。"}` 等格式；安全過濾器或未預期錯誤仍以實際 HTTP 狀態為準。既有對話在對方帳號刪除後仍可查閱和標記自己的歷史收件訊息，但不能對已刪除會員新增訊息。

## 3. 請求與回應範例

以下 ID、時間及文字均為格式示意。

### 聊天清單

`GET /api/messages/conversations?limit=20`，可附上前一頁的 `nextCursor` 作為 `cursor`。預設 20，範圍 1–50。依各對話最新訊息的時間及 ID 降冪排序。

```json
{
  "items": [
    {
      "peer": {"id": 2, "displayName": "範例會員"},
      "lastMessage": {
        "id": "msg:1:12345678-1234-4234-8234-123456789abc",
        "senderId": 1,
        "receiverId": 2,
        "productId": null,
        "content": "您好",
        "sentAt": "2026-12-19T00:00:00Z",
        "readAt": null
      },
      "unreadCount": 0
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

### 歷史訊息與增量查詢

`GET /api/messages/with/2?limit=50`，預設 50，範圍 1–100。省略游標取得最近一頁；`before` 取得較早訊息，`after` 取得較新訊息，兩者不可同時提供。

```json
{
  "peer": {"id": 2, "displayName": "範例會員"},
  "items": [],
  "nextCursor": null,
  "latestCursor": null,
  "hasMore": false
}
```

非空的 `items` 元素與聊天清單的 `lastMessage` 格式一致，依時間和 ID 升冪回傳。

### 傳送訊息

`POST /api/messages/with/2`，Content-Type 為 application/json。

```json
{
  "clientMessageId": "12345678-1234-4234-8234-123456789abc",
  "content": "您好",
  "productId": null
}
```

- `clientMessageId` 為標準 UUID，每次新傳送使用 `crypto.randomUUID()`。
- `content` 不可空白，最多 2000 個 Java UTF-16 字元，後端去除頭尾空白。
- `productId` 可省略或為 null；有值時最多 100 字元，必須為可查閱商品且賣家為其中一位對話參與者。

成功回傳單筆 MessageView（格式同上方 `lastMessage`）。首次建立為 201，已成功的相同請求重試為 200，原訊息時間及已讀狀態保留。逾時或伺服器錯誤不能判定是否已提交，請用相同 UUID、對象及內容重試。

### 未讀統計

`GET /api/messages/unread`，可附 `peerId=2&limit=50`。預設 50，範圍 1–100，總數與各對話數量不受 limit 限制。未指定對象時 `items` 為空陣列；指定時另回傳該對象最早的未讀收件訊息。

```json
{
  "totalUnread": 3,
  "conversations": [{"peerId": 2, "unreadCount": 3}],
  "items": [],
  "hasMore": false
}
```

`items` 元素為 MessageView。指定對象時若未讀超過 limit，`hasMore` 為 true；此 API 沒有未讀訊息分頁游標。

### 標記已讀

`PATCH /api/messages/with/2/read`

```json
{
  "messageIds": ["msg:2:12345678-1234-4234-8234-123456789abc"]
}
```

每批 1–100 個 ID，每個不得空白且最多 100 字元。後端會先驗證整批是否為登入會員向指定對象收取的訊息，再用伺服器時間更新未讀項目；任何不屬於該收件人的 ID 都回傳 404。重複已讀保留第一次時間，成功為 204。

### 商品／訂單入口

`GET /api/messages/context/product/PRODUCT_ID` 或 `GET /api/messages/context/order/ORDER_ID`。

```json
{"peerId": 2}
```

商品沿用可見性及賣家驗證，訂單限買賣雙方，後端決定另一方會員 ID。前端使用 `messages.html?productId=...` 或 `?orderId=...`，驗證後轉成 `messages.html?peerId=2` 並載入既有歷史。商品下架／刪除不刪除原本聊天紀錄。

## 4. MongoDB 資料模型

Collection 為 `messages`，保留七個業務欄位。

| 欄位 | Java／BSON 型別 | 說明 |
| --- | --- | --- |
| `_id` | String / String | `msg:{senderId}:{clientMessageId}`，唯一鍵；API 欄位為 id |
| `senderId` | Long / Int64 | 傳送會員 ID |
| `receiverId` | Long / Int64 | 收件會員 ID |
| `productId` | String / String 或 null | 選填，關聯商品 |
| `content` | String / String | 文字訊息 |
| `sentAt` | Instant / Date | 後端時間，毫秒精度 |
| `readAt` | Instant / Date 或 null | null 或未設定表示未讀 |

沿用 Spring Data 的型別中繼資料（例如 `_class`）。沒有 conversations Collection 或 TTL。

| 索引 | 欄位順序（1 升冪、-1 降冪） |
| --- | --- |
| `_id_` | `_id: 1`，MongoDB 唯一索引 |
| `messages_sender_history` | senderId: 1, receiverId: 1, sentAt: -1, _id: -1 |
| `messages_receiver_history` | receiverId: 1, senderId: 1, sentAt: -1, _id: -1 |
| `messages_unread` | receiverId: 1, readAt: 1, senderId: 1, sentAt: 1, _id: 1 |

MessageIndexInitializer 在啟動時補建具名索引。不刪除或重建既有資料，權限不足或索引衝突會影響啟動。

## 5. Cursor 與前端更新

游標是 Base64 URL-safe（無 padding）的時間毫秒值與訊息 ID。由後端回傳，前端視為不透明字串，直接透過 URLSearchParams 帶入。

| 查詢 | 接續方式 |
| --- | --- |
| 對話清單 | 有更多時使用 `nextCursor` 作為 `cursor` |
| 較早歷史 | 有更多時使用 `nextCursor` 作為 `before` |
| 增量訊息 | 使用 `latestCursor` 作為 `after`；有更多時可用 `nextCursor` 繼續 |

聊天室每輪完成後等 1000ms 再執行，單輪最多補四頁增量；每五輪開始核對近期及已載入範圍（每輪最多一頁），更新既有 readAt 及補收較晚寫入的訊息。清單在未讀增加時更新，平時每十五輪補查。訊息 ID 去重並保留較新的已讀狀態及捲動位置。

其他使用共用導覽列的頁面在登入後每輪等待 5000ms 查詢未讀總數。聊天室直接共用本頁統計；背景分頁暫停、恢復可見時同步，網路失敗退避 5、10、30 秒，401 停止。每支請求有 10 秒逾時，403 寫入重取 CSRF 最多一次。切換對話取消過期 GET，不取消已送出的 POST 或 PATCH。

只有進入可見範圍的收件未讀訊息會標記已讀（一般訊息至少半高，超長訊息至少可視區半高）。全站聊天室紅點依 totalUnread 大於零顯示，與通知紅點分開。

前端使用 `messageApi.js` 封裝請求，例：

```javascript
import { sendMessage } from './javascripts/message/messageApi.js';

const data = { clientMessageId: crypto.randomUUID(), content: '您好' };
await sendMessage(2, data); // 失敗重試使用原 data
```

## 6. 聊天通知及一致性

新訊息與 CHAT_MESSAGE 通知在既有 MongoTransactionManager 的同一筆交易寫入 messages 和 notifications。通知 ID 為 `chat-message:{messageId}`，收件者為接收訊息的會員，targetType 為 CHAT、targetId 為傳送者會員 ID 字串，通知內容不包含私人訊息。

任一寫入失敗回滾；相同 UUID 重試查詢既有訊息，不重複建立通知。提交後透過 `GET /api/notifications/order-stream` 共用 SSE 連線向收件人送出 `chat-message`，前端刷新通知鈴鐺或通知中心，不觸發訂單清單刷新。SSE 失敗不影響已儲存資料，重新連線會重查通知。點擊聊天通知開啟 `messages.html?peerId=...`，通知已讀與聊天已讀獨立。

MongoDB 必須支援多文件交易（Replica Set 或支援交易的叢集）。目前 compose.yaml 未設定 Replica Set，單機 MongoDB 可能無法傳送新版訊息。請使用已確認的交易環境；一般測試不連共享 Atlas。

## 7. 測試與限制

從專案根目錄執行：

```powershell
Set-Location frontend
npm.cmd test
```

或在 backend 執行：

```powershell
.\mvnw.cmd "-Dtest=MessageServiceTests,MessageQueryRepositoryTests,MessageHttpTests" "-Dmessage.mongo.enabled=false" test
```

2026-12-19 BFCache 修正後回歸結果：完整前端 118 項通過，失敗 0。前次聊天室後端 34 項通過，本次僅修正前端生命週期，未重跑後端。自動化測試涵蓋身分隔離、交易入口、游標、UUID 重試、並行、通知回滾呼叫、已讀、前端輪詢及 BFCache 返回。開發者已回報雙帳號瀏覽器及 Atlas 聊天功能、聊天通知與 SSE 人工整合測試成功；Mock 測試不等於真實資料庫故障回滾或效能測試。

NFR-05（2 秒內收到訊息）及 NFR-07（50 人同時使用）尚未正式量測。增量游標無法單獨涵蓋較晚落庫的舊排序鍵，已載入範圍之外仍需歷史翻頁；已讀同步受定期核對頻率影響。第一版只支援文字。

離開聊天室時暫停輪詢、隱藏私人資料並鎖定操作。從 BFCache 返回後，先呼叫 /api/auth/me 驗證身分；同帳號保留對話、草稿與捲動位置，確認後恢復輪詢。不同帳號清除舊資料並進入不帶 peerId、商品或訂單參數的聊天室首頁；401 清除並導向登入，網路錯誤則維持鎖定直到重新驗證成功。既有寫入請求不被視為撤銷，過期回應不能更新畫面，尚未送出的 CSRF 重試亦會停止。導覽列清除舊紅點，通知列表與 SSE 在返回時重新依當前 Session 查詢。相關 Mock 測試已通過，實際瀏覽器 BFCache 跨帳號情境仍待人工驗證。

## 8. 相關檔案

- 後端 `backend/src/main/java/com/NTOUMarketplace/backend/message/` — Message、MessageController、MessageService、MessageRepository、MessageQueryRepository、MessageMemberQueryRepository、MessageCursor、MessageView、MessageErrors、MessageIndexInitializer。
- 前端 `frontend/messages.html`、`frontend/messages.css` 與 `frontend/javascripts/message/` — messageApi、messagePage、messagePolling、messageUnread。
- 通知相關請參考 [NOTIFICATION_API.md](NOTIFICATION_API.md)。
- 測試 `backend/src/test/java/com/NTOUMarketplace/backend/message/`、`frontend/tests/message.test.mjs`、`frontend/tests/messageUnread.test.mjs`。
