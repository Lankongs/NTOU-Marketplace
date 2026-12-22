# NTOU Marketplace｜海大校園拍賣平台

國立臺灣海洋大學學生可以在這裡刊登二手商品、直接購買或參與競標，並透過聊天室與對方約定交易方式。

![Java 17](https://img.shields.io/badge/Java-17-orange)
![Spring Boot 4.1.1](https://img.shields.io/badge/Spring%20Boot-4.1.1-green)
![MongoDB Atlas](https://img.shields.io/badge/MongoDB-Atlas-47A248)
![Render](https://img.shields.io/badge/Deploy-Render-46E3B7)

## 線上網站

**[前往 NTOU Marketplace](https://ntou-marketplace.onrender.com/)** · [會員登入](https://ntou-marketplace.onrender.com/login.html) · [會員註冊](https://ntou-marketplace.onrender.com/register.html)

使用 `@mail.ntou.edu.tw` 結尾的海大信箱註冊，收到驗證信後請在 5 分鐘內輸入驗證碼。使用線上網站無須安裝開發工具。

> Render 免費服務閒置後會休眠。首次開啟可能需要等待 1～2 分鐘，休眠期間競標結算與訂單排程也可能延遲。展示前請先開啟網站，確認商品已載入。

## 主要功能

| 功能模組 | 功能說明 |
|---|---|
| 會員系統 | 校園信箱驗證、註冊、登入、個人資料管理 |
| 商品管理 | 商品刊登、編輯、上下架、圖片上傳 |
| 商品瀏覽 | 關鍵字搜尋、分類、篩選、瀏覽紀錄 |
| 直購系統 | 購物車、商品結帳、訂單建立 |
| 競標系統 | 商品出價、競標追蹤、自動結標 |
| 訂單管理 | 買賣雙方訂單管理、交易狀態更新 |
| 聊天系統 | 買賣雙方即時聊天、未讀訊息提示 |
| 通知系統 | 競標通知、訂單通知、未讀通知 |
| 評價系統 | 交易評價、會員評價查詢 |
| 檢舉與管理 | 商品檢舉、管理員審核、交易停權 |

## 技術架構

| 類別 | 使用技術 |
|---|---|
| 前端 | HTML5、CSS3、JavaScript、Bootstrap 5 |
| 後端 | Java 17、Spring Boot 4.1.1 |
| 身分驗證 | Spring Security |
| 資料庫 | MongoDB Atlas |
| 郵件服務 | 線上使用 Gmail API 與 OAuth 2.0，本機啟動腳本支援 Gmail SMTP |
| 建置工具 | Maven Wrapper |
| 容器化 | Docker |
| 雲端部署 | Render |
| 版本控制 | Git、GitHub |
| 持續整合 | GitHub Actions |

## 系統架構

```mermaid
flowchart TD
    A[使用者瀏覽器] -->|HTTPS| B
    subgraph render["Render 雲端平台"]
        B[Spring Boot] --> C[前端靜態資源]
        B --> D[REST API]
        D --> E[身分驗證與業務邏輯]
    end
    E --> F[(MongoDB Atlas)]
    E --> G[Gmail API]
    G --> H[海大學生信箱]
```

## 專案結構

```text
NTOU-Marketplace/
├── backend/             # Spring Boot 後端
│   ├── src/main/        # 後端程式及設定
│   ├── src/test/        # 後端測試
│   ├── pom.xml          # Maven 相依套件
│   ├── mvnw             # macOS / Linux 建置腳本
│   └── mvnw.cmd         # Windows 建置腳本
├── frontend/            # 前端頁面及樣式
│   ├── javascripts/     # 前端功能邏輯
│   ├── image/           # 圖片資源
│   ├── tests/           # 前端測試
│   └── index.html       # 首頁
├── docs/                # 開發及 API 文件
├── .github/workflows/   # GitHub Actions
├── Dockerfile           # 容器建置設定
├── render.yaml          # 新建 Render Blueprint 的範本
├── compose.yaml         # 本機 MongoDB 設定
├── start.cmd            # Windows 啟動腳本
├── start.sh             # macOS / Linux 啟動腳本
└── README.md
```

## 本機開發環境

### 1. 準備環境

- 安裝 JDK 17 和 Git。專案已附 Maven Wrapper。
- 使用本機資料庫時，請安裝 MongoDB 或具備 Compose 的 Docker。
- 執行前端測試時需要 Node.js 和 npm。

### 2. 取得專案

```bash
git clone https://github.com/Lankongs/NTOU-Marketplace.git
cd NTOU-Marketplace
git switch develop
```

### 3. 啟動網站

如果要使用本機資料庫，請先啟動 MongoDB。使用 Docker 的組員可在專案根目錄執行以下指令。

```bash
docker compose up -d
```

**Windows** 可雙擊 `start.cmd`，或在 PowerShell 執行以下指令。

```powershell
.\start.cmd
```

**macOS / Linux** 請在專案根目錄執行以下指令。

```bash
bash start.sh
```

### 4. 選擇資料庫

| 選項 | 模式 | 資料庫 |
|---|---|---|
| `1` | 本機展示 | `ntou_marketplace_demo` |
| `2` | 團隊共用 Atlas | `ntou_marketplace_dev` |

選擇 `2` 時，依序輸入團隊授權的資料庫帳號和密碼，並確認 Atlas 已允許目前的 IP 連線。此模式不需要啟動本機 MongoDB。

> **線上網站與選項 2 共用同一份資料。** 本機下單、刪除資料或執行背景排程都可能影響線上交易。測試資料異動時建議選 `1`，避免多個後端同時處理共用資料庫的排程。

### 5. 選擇寄信模式

| 選項 | 說明 |
|---|---|
| `1` | 使用 Gmail SMTP 寄送註冊驗證信，依提示輸入寄件信箱和 16 碼 Gmail 應用程式密碼 |
| `2` | 僅供既有會員登入，不寄送驗證信，無法註冊新帳號 |

### 6. 開啟本機網站

啟動完成後，開啟 [首頁](http://localhost:8080/)、[登入頁](http://localhost:8080/login.html) 或 [註冊頁](http://localhost:8080/register.html)。

**快速展示** 可依序選擇資料庫 `1`、寄信模式 `2`，再使用下列帳號登入。此帳號僅在本機 `demo` 模式建立。

| 帳號 | 密碼 |
|---|---|
| `demo` | `Campus123!` |

## 雲端部署

Render 從專案根目錄的 [Dockerfile](Dockerfile) 建置服務。Maven 將前端靜態資源與 Spring Boot 後端打包為同一個 JAR，由同一個服務提供網頁和 API。

### 自動部署

現有 Render 服務已透過 GitHub 連結此儲存庫，追蹤 `develop` 分支，**Auto-Deploy** 設為 **On Commit**。每當 `develop` 收到新提交，Render 就會自動建置並部署該版本。建立 PR 或更新功能分支時，線上網站會維持原版本。

這個設定由 Render 控制台管理。[render.yaml](render.yaml) 是另建 Blueprint 的範本，預設關閉自動部署。若用範本建立新服務，請另外指定 `develop` 並開啟 **On Commit**。

### 環境變數

| 變數名稱 | 用途 |
|---|---|
| `MONGODB_URI` | MongoDB Atlas 連線字串，須包含目標資料庫名稱 |
| `GMAIL_USERNAME` | 已授權的寄件 Gmail 信箱 |
| `GMAIL_CLIENT_ID` | Google OAuth 用戶端 ID |
| `GMAIL_CLIENT_SECRET` | Google OAuth 用戶端密鑰 |
| `GMAIL_REFRESH_TOKEN` | 具備 `gmail.send` 權限的 OAuth 更新權杖 |
| `PORT` | Render 提供的服務連接埠，本機預設為 `8080` |

在 Render 的 **Environment** 設定連線與寄信資訊。請勿將資料庫密碼、OAuth 密鑰或權杖提交至 GitHub。

部署時請確認 Atlas 已允許服務的對外 IP。若 Google OAuth 仍在測試模式，寄信授權的更新權杖通常會在 7 天後到期。展示前請實測收信，必要時重新授權並更新 `GMAIL_REFRESH_TOKEN`。

## 自動化測試

下列指令均從專案根目錄開始執行。

### 前端測試

```bash
cd frontend
npm ci
npm test
```

### 後端測試

先啟動本機 MongoDB，再設定 `TEST_MONGODB_URI`。請使用獨立的測試環境，避免測試影響團隊 Atlas 資料。

**Windows PowerShell**

```powershell
cd backend
$env:TEST_MONGODB_URI = "mongodb://127.0.0.1:27017"
.\mvnw.cmd test
```

**macOS / Linux**

```bash
cd backend
TEST_MONGODB_URI=mongodb://127.0.0.1:27017 bash mvnw test
```

## Git 分支管理

| 分支 | 用途 |
|---|---|
| `main` | 穩定版本 |
| `develop` | 團隊整合分支，也是 Render 自動部署的來源 |
| `feature/*` | 新功能開發 |
| `fix/*` | 問題修復 |

```mermaid
flowchart LR
    A["feature/* 或 fix/*"] --> B[Pull Request]
    B --> C[Code Review]
    C --> D[develop]
    D -->|On Commit| E[Render 自動建置與部署]
    E -->|健康檢查通過| F[線上網站]
```

### 如何確認新版本已上線

1. 將功能分支的 PR 指向 `develop`。審查通過並合併後，記下 GitHub 上 `develop` 的最新提交代碼。
2. 在 Render 的 **Deploys** 找到相同提交，確認該次部署由 Git 推送觸發，且狀態為 **Live**。只看到先前版本仍在線上，無法判定這次部署成功。
3. 開啟 [首頁](https://ntou-marketplace.onrender.com/) 和 [註冊頁](https://ntou-marketplace.onrender.com/register.html)，確認商品與表單正常載入。

如果沒有新部署紀錄，請檢查 GitHub App 的儲存庫授權，以及 Render 的 **Branch** 和 **Auto-Deploy** 設定。若部署失敗，請查看該次部署的建置與啟動日誌。

## 相關文件

- [團隊 GitHub 開發指南](docs/GITHUB_TEAM_GUIDE.md)
- [會員登入說明](docs/MEMBER_LOGIN.md)
- [MongoDB 遷移說明](docs/MONGODB_MIGRATION.md)
- [商品 API](docs/PRODUCT_API.md)
- [商品追蹤功能](docs/PRODUCT_TRACKING.md)
- [聊天室 API](docs/MESSAGE_API.md)
- [通知 API](docs/NOTIFICATION_API.md)
- [管理員檢舉審核](docs/admin-report-review.md)
