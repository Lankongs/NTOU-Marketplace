# PR 1　舉報、人工審核與處分紀錄

基底為 develop 1729637f5f32424611041a02d4831e504196b3c4。PR 1 可單獨套用。PR 2 才會攔截新交易、凍結商品及整合得標履約。部署 PR 2 前請勿將本版當作已生效的交易限制。此版沒有 72 小時自動建案排程，需待正式得標紀錄可用。

## PowerShell 套用

在乾淨的專案根目錄執行，先將 Patch 放在下載資料夾。若工作目錄不乾淨或基底不同，先保留自己的變更並確認版本。下列操作不修改遠端。

```powershell
$patch = Join-Path $HOME 'Downloads\01-admin-report-review.patch'
git status --short
git rev-parse HEAD
git apply --check --whitespace=error $patch
if ($LASTEXITCODE -eq 0) { git apply $patch }
git status --short
```

## 建立獨立管理員

請用獨立的開發或測試 MongoDB replica set，先確認資料庫名稱與連線目標。應用程式啟動會建立索引，並可能啟動專案既有排程。請勿藉由測試初始化去改動共享環境。以下示範僅使用本機專用 localTest，使用新開的 PowerShell。既有開發環境請依團隊核准的設定替換 URI。一般啟動也要指向剛才的相同資料庫。

1. 使用全新帳號，限 4 到 64 位英數、句點、底線或連字號。名稱最長 100 字。
2. 使用密碼管理器產生獨立密碼，至少 16 字，UTF-8 最多 72 bytes。不要把密碼放入原始碼、命令列參數、截圖或紀錄檔。
3. 一次性啟動時不使用 demo。等到應用程式已就緒且確認沒有初始化錯誤，以 Ctrl+C 停止。若帳號已存在，程序會拒絕升級。請勿重複使用初始化 Profile。

```powershell
Push-Location backend
$env:SPRING_MONGODB_URI = 'mongodb://127.0.0.1:37941/ntou_report_dev?directConnection=true&replicaSet=localTest'
try {
    $env:NTOU_ADMIN_ACCOUNT = Read-Host '新管理員帳號'
    $env:NTOU_ADMIN_DISPLAY_NAME = Read-Host '顯示名稱'
    $secret = Read-Host '管理員密碼' -AsSecureString
    $env:NTOU_ADMIN_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
    .\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=admin-bootstrap' '-Dspring-boot.run.arguments=--server.address=127.0.0.1 --server.port=0'
} finally {
    Remove-Item Env:NTOU_ADMIN_PASSWORD,Env:NTOU_ADMIN_ACCOUNT,Env:NTOU_ADMIN_DISPLAY_NAME -ErrorAction SilentlyContinue
    Remove-Variable secret -ErrorAction SilentlyContinue
    Pop-Location
}
```

平常以原本啟動方式執行，不開 admin-bootstrap。用一般登入頁登入後，管理員由「案件管理」或 admin.html 進入。若啟動程序遭強制中斷，請關閉該 PowerShell，避免保留暫時環境變數。

## 會員操作與驗收

- 登入會員從買賣訂單詳情或競標商品頁進入舉報。已下架時，可從 myReports.html 輸入原競標商品 ID。請提供文字證據，切勿附上無關個資。後端僅接受一筆交易參照，由登入者及交易資料推導另一方。同一會員對同一筆交易同時只允許一件待審案。
- 訂單可由買賣雙方互相舉報。競標參與者可舉報賣家，賣家須等已結標且有得標者才能舉報對方。交易快照只保存必要資料，不複製地址、完整付款資訊或私人聯絡資料。
- 管理員從待審案件檢視文字證據與交易快照。駁回理由會提供給舉報者，其他處分理由會通知當事人，請勿填入內部備註。已停權者不可再次停權，仍可記警告。復權必須填寫理由，且版本與原查詢相符。
- 使用另一個一般會員確認無法讀取他人案件或管理資料。以兩個視窗同時審核，確認只產生一次處分。檢查警告不自動停權、停權後仍可登入、站內通知與復權歷史存在。
- 站內通知與案件、處分寫入同一交易。寫入失敗會回滾，請先重查案件狀態再重試。既有 members 文件不需搬移。新增 member_roles、reports、member_trading_status、disciplinary_actions，沿用 notifications。資料庫應限制直接修改與刪除稽核資料的權限。

## 測試

在專案根目錄執行。先使用 JDK 17 或更高版本的完整 JDK 及 Node.js。以下指定測試使用 Mock，不需連線正式資料庫。

```powershell
Push-Location backend
try {
    .\mvnw.cmd '-Dtest=AdminBootstrapTest,ReportSecurityTest,ReportServiceTest' test
} finally { Pop-Location }
Push-Location frontend
try {
    node --test tests/report.test.cjs
    npm test
} finally { Pop-Location }
```

### 選用本機 MongoDB 整合測試

需本機 mongod 及 mongosh。專用測試埠必須未被其他服務使用。第一個 PowerShell 啟動全新的本機資料目錄，僅接受 loopback。

```powershell
$db = Join-Path $env:TEMP ("ntou-test-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $db
mongod --dbpath $db --replSet localTest --bind_ip 127.0.0.1 --port 37941
```

確認上方 mongod 成功啟動後，在另一個 PowerShell 執行一次初始化。若已經是初始化完成的專用測試實例，略過這兩行。

```powershell
mongosh 'mongodb://127.0.0.1:37941/?directConnection=true' --eval "rs.initiate({_id:'localTest',members:[{_id:0,host:'localhost:37941'}]})"
mongosh 'mongodb://127.0.0.1:37941/?directConnection=true' --eval 'db.hello()'
```

等到 isWritablePrimary 為 true 後，在專案根目錄執行。測試固定檢查 replica set、埠與單一主機，隨機建立 ntou_report_it_ 開頭的資料庫，結束時只清除此測試庫。未啟用時測試會跳過。完成後以 Ctrl+C 停止專用 mongod。

```powershell
Push-Location backend
try {
    $env:NTOU_LOCAL_REPORT_TEST = '1'
    .\mvnw.cmd '-Dtest=ReportMongoTest' test
} finally {
    Remove-Item Env:NTOU_LOCAL_REPORT_TEST -ErrorAction SilentlyContinue
    Pop-Location
}
```

## 還原

先保留套用後自行編輯的內容。從專案根目錄執行。若後續也已套用 PR 2，須先反向套用 PR 2。

```powershell
$patch = Join-Path $HOME 'Downloads\01-admin-report-review.patch'
git apply --reverse --check $patch
if ($LASTEXITCODE -eq 0) { git apply --reverse $patch }
git status --short
```

反向套用只還原程式碼，不刪除管理員、案件與處分資料。原版會將所有會員視為 MEMBER，回退前應停用管理員登入或隔離該環境。不可為了還原程式碼而清除共享資料。
