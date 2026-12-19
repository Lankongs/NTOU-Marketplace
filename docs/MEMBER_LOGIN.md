# 會員登入：啟動、展示與前端串接

本功能整合至現有 Spring Boot 4.1.1 / Java 17 專案，使用 Spring Security 與 MongoDB。沿用團隊的 `frontend/index.html`，登入成功後回到同一個首頁，顯示會員名稱與登出按鈕。訪客仍可瀏覽首頁。

## 本機啟動

需要 JDK 17 以上與網路（首次 Maven 下載套件需要）。專案已附 Maven Wrapper，不必自行安裝 Maven；使用本機模式時才需要啟動 MongoDB（可在根目錄執行 `docker compose up -d`，詳見 [MongoDB 設定與遷移](MONGODB_MIGRATION.md)）。

Windows 雙擊根目錄的 `start.cmd`，macOS／Linux 執行 `bash start.sh`。先選資料庫，再選寄信模式。

| 資料庫選項 | Spring profile | 資料庫 | 登入方式 |
|---|---|---|---|
| 1 本機 | `demo` | `127.0.0.1:27017/ntou_marketplace_demo` | 提供 demo 帳號 |
| 2 共用雲端 | `atlas` | `ntou_marketplace_dev` | 使用雲端既有會員或完成信箱驗證後註冊 |

選雲端時，輸入 Atlas 資料庫使用者名稱和原始密碼。啟動檔會替密碼做 URI 編碼，請勿預先編碼。請確認 Atlas 已允許目前 IP。連線失敗時請核對帳密、網路和存取權限。兩個資料庫不會同步或搬移資料。

第二個選單可選 `1` 設定 Gmail 並啟用註冊，或選 `2` 關閉寄信，使用既有帳號登入。選單只為這次啟動設定連線和寄信，不沿用既有的 MongoDB URI 或 Gmail 環境變數。

若要略過選單並沿用環境變數，可直接執行 Maven。以下是本機展示範例。

```powershell
cd backend
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=demo"
```

開啟 http://localhost:8080/login.html 。測試帳號為 `demo`，密碼為 `Campus123!`。按「填入測試帳密」後按登入，即可進入既有首頁。按登出回到登入頁。

保持命令列執行中；Ctrl+C 停止。若出現埠號被使用，可指定其他埠：

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=demo" "-Dspring-boot.run.arguments=--server.port=8081"
```

改開 http://localhost:8081/login.html 。這個版本使用 8080，不需啟動之前獨立 Node.js 展示的 3000。

只有 `demo` profile 會建立測試會員，資料存於 `ntou_marketplace_demo`（可用 `MONGODB_DEMO_URI` 指定）。一般啟動不建立測試會員，資料庫是 `ntou_marketplace_dev`（可用 `MONGODB_URI` 指定）。帳號已存在時不覆蓋密碼。請勿將 demo profile 用在正式網站。

## 展示順序

1. 未登入開啟 `/home`，會被導向登入頁；`/index.html` 仍是公開訪客首頁。
2. 用錯誤密碼登入，顯示「帳號或密碼錯誤」。
3. 用測試帳密登入，回到既有首頁，使用者按鈕顯示「海大同學（demo）」。
4. 重新整理仍保持登入。
5. 按登出後回到登入頁；舊 Session 無法再查會員資料。

## 檔案位置

| 位置 | 功能 |
| --- | --- |
| `backend/.../auth/SecurityConfig.java` | Security 設定、Session、CSRF、登出、存取限制 |
| `backend/.../auth/AuthController.java` | JSON 登入、目前會員、CSRF token API |
| `backend/.../auth/MemberRepository.java` | MongoDB 會員查詢、唯一帳號索引與原子數字 ID |
| `backend/.../auth/DemoMemberInitializer.java` | demo profile 建立測試會員 |
| `backend/.../auth/LoginThrottle.java` | 來源 IP 登入速率限制 |
| `frontend/login.html`、`frontend/auth.css` | 獨立登入畫面樣式，不改首頁 CSS |
| `frontend/javascripts/auth/api.js` | 共用 API 與 CSRF 請求處理 |
| `frontend/javascripts/auth/login.js` | 登入畫面事件 |
| `frontend/javascripts/auth/member.js` | 既有首頁會員名稱、登入入口、登出 |

`backend/.../auth` 的完整路徑是 `backend/src/main/java/com/NTOUMarketplace/backend/auth`。

## API 契約

前後端同來源，由 Spring Boot 一起提供。Maven 會將 `frontend/` 的網頁、樣式、圖片與 JavaScript 打包到靜態資源，不包含 node_modules。修改前端後重新啟動 Maven 即更新。

### 1. 取得 CSRF token

`GET /api/auth/csrf`，回傳：

```json
{"headerName":"X-CSRF-TOKEN","token":"實際隨機token"}
```

必須保留此請求的 Cookie。所有 POST（含登入、登出）都需使用回傳的 `headerName` 作為請求標頭名稱，值填 `token`。

### 2. 登入

`POST /api/auth/login`，`Content-Type: application/json`：

```json
{"account":"demo","password":"Campus123!"}
```

成功為 200，設定 HttpOnly 的 `JSESSIONID` Cookie，回傳：

```json
{"user":{"id":1,"account":"demo","displayName":"海大同學"}}
```

帳號忽略頭尾空白與大小寫。密碼不去空白；BCrypt 限制最多 72 個 UTF-8 位元組，因此中文等字元會佔多個位元組。登入時更換 Session，登入前的 CSRF token 同時失效。

### 3. 目前會員

`GET /api/auth/me`，成功回傳與登入相同的 user；未登入或 Session 失效回傳 401。

### 4. 登出

先重新取得 CSRF token，再呼叫 `POST /api/auth/logout`。成功為 200，清除 Session 與 Cookie，回傳 `{"message":"已登出。"}`。

共用的 `post()` 函式已負責每次 POST 前取得 token。前端不需使用 localStorage 儲存密碼或登入憑證。

### 5. 註冊

執行 `start.cmd` 或 `bash start.sh`，選好資料庫後在寄信選單選 `1`，輸入寄件 Gmail 和 [Google 應用程式密碼](https://myaccount.google.com/apppasswords)（需先啟用兩步驟驗證）。密碼輸入會隱藏，只在本次啟動使用。請勿輸入 Google 登入密碼或將憑證提交至 Git。其他環境可設定 `GMAIL_USERNAME` 和 `GMAIL_APP_PASSWORD`（去除空格），再直接啟動 Spring Boot。需允許連線至 smtp.gmail.com 的 587 埠。

開啟 http://localhost:8080/register.html ，填入海大信箱，按「寄送驗證碼」。查看收件匣與垃圾郵件，填入最新的六位數驗證碼及其他註冊資料。成功後回登入頁登入。既有帳號不需補驗。未設定寄件憑證時仍可登入，寄信會回傳 503。

`POST /api/auth/registration-code` 需要 CSRF token，JSON 欄位為 `email`。寄送成功回傳 200。每個信箱間隔 60 秒，24 小時最多 5 次，每個 IP 每小時 20 次，全站每 24 小時 450 次，含寄送失敗，超限回傳 429。限流適用於單一後端實例。MongoDB 的 registrationMailAttempts 保留約一天的寄送紀錄。registrationCodes 只儲存驗證碼雜湊、信箱、剩餘次數和期限，5 分鐘過期，最多嘗試 5 次。重寄成功會取代舊碼，驗證通過即刪除。

`POST /api/auth/register` 需要 CSRF token，JSON 欄位為 `account`、`displayName`、`password`、`email`、`code`（六位數字串，保留開頭的 0）。
後端檢查信箱格式及網域，網域須為 `mail.ntou.edu.tw`（忽略大小寫），並將信箱存入會員資料。
帳號允許 3 至 100 個英文字母、數字、底線、句點或連字號，忽略頭尾空白與大小寫。
顯示名稱必填且最多 100 字元，密碼至少 8 字元且最多 72 個 UTF-8 位元組。
成功回傳 201，資料不合法回傳 400，已登入或帳號／海大信箱重複時回傳 409，嘗試過於頻繁回傳 429。
信箱比對忽略大小寫。

### 錯誤格式

```json
{"message":"帳號或密碼錯誤。"}
```

- 400：空白、過長欄位或無效 JSON。
- 401：帳密錯誤／未登入。
- 403：CSRF token 缺少或失效；重新取得 token 後再操作。
- 429：同一來源 IP 在 15 分鐘內已嘗試 10 次；成功登入會清除計數。

Postman 也需要先呼叫 csrf API，保留 Cookie，再使用 token 標頭送登入／登出。

## 資料與安全行為

- 密碼以 BCrypt（cost 12）儲存，不存明文；會員查詢使用字串相等條件，不解析使用者提供的查詢 JSON。
- 登入狀態保存在伺服器 HttpSession，閒置 60 分鐘到期；重啟後失效。
- 身分取自 Spring Security，不相信前端提供的會員 ID。
- `/api/**` 預設要求登入，訪客可取得 CSRF token、登入及註冊。
- Cookie 設定 HttpOnly、SameSite=Lax；保留 Spring Security 預設 CSRF 保護。
- 本機僅監聽 127.0.0.1；正式部署須配置 HTTPS、Secure Cookie、正式資料庫與 Session 儲存策略。
- 信箱驗證僅確認收信權限，無法確認在學狀態；訪客可瀏覽 `GET /api/products`，個人商品 `GET /api/products/mine` 需登入。
- 既有商品表單仍是前端展示；未來交易 API 需檢查登入會員與商品擁有者。

## 測試與打包

在 `backend/`：

```powershell
.\mvnw.cmd test
.\mvnw.cmd package
```

測試需要真實 MongoDB，預設連到 `127.0.0.1:27017`，或指定 `TEST_MONGODB_URI`。測試覆寫資料庫名稱為隨機 `ntou_test_*`，結束後刪除該測試資料庫，不動本機展示資料庫。包含真實 HTTP 的登入成功／失敗、輸入檢查、SQL／MongoDB 注入字串、CSRF、Session 更換、登出後拒絕舊 Cookie、會員資料與密碼雜湊、登入限流與時間到期解除等案例。

打包後可以執行：

```powershell
java -jar target/backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=demo
```

前端已包含在 jar，無需再開 Live Server。若改成獨立前端主機或連接埠，需另設代理／CORS 與 Cookie 策略。

## MongoDB 與既有資料

連線環境變數、商品分支整合範圍與既有資料說明請見 [MONGODB_MIGRATION.md](MONGODB_MIGRATION.md)。
