# NTOU-Marketplace
A campus marketplace for NTOU students, supporting direct purchases, auctions, and second-hand trading.

## 會員登入展示

先啟動 MongoDB（根目錄執行 `docker compose up -d`，或使用自行管理的 MongoDB），Windows 雙擊 `start.cmd`，macOS／Linux 在根目錄執行 `bash start.sh`。

1. 需要註冊時選 `1`，輸入寄件 Gmail 和 16 碼應用程式密碼，再開啟 [註冊頁](http://localhost:8080/register.html)。
2. 只測試既有帳號時選 `2`，不用設定信箱，直接開啟 [登入頁](http://localhost:8080/login.html)。這個模式不寄信，也無法註冊。

測試帳號：`demo`，密碼：`Campus123!`（僅 demo profile）。

啟動、測試與 API 串接方式請參閱 [會員登入說明](docs/MEMBER_LOGIN.md)。

MongoDB 連線環境變數、啟動與測試方式請參閱 [MongoDB 遷移說明](docs/MONGODB_MIGRATION.md)。
