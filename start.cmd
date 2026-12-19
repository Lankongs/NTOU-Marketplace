@echo off
setlocal
cd /d "%~dp0backend" || exit /b 1
echo NTOU Marketplace
powershell.exe -NoProfile -Command ^
  "$ErrorActionPreference='Stop';" ^
  "function Read-Selection($prompt) {" ^
  "  do { $value=Read-Host $prompt } until ($value -in '1','2'); return $value" ^
  "};" ^
  "function Read-Secret($prompt) {" ^
  "  $secret=Read-Host $prompt -AsSecureString;" ^
  "  try { if (!$secret.Length) { throw 'Password cannot be empty.' }; return [System.Net.NetworkCredential]::new('', $secret).Password }" ^
  "  finally { $secret.Dispose() }" ^
  "};" ^
  "$env:SPRING_MONGODB_URI=$env:SPRING_MONGODB_DATABASE=$env:MONGODB_URI=$env:MONGODB_DEMO_URI=$null;" ^
  "$env:SPRING_MAIL_USERNAME=$env:SPRING_MAIL_PASSWORD=$env:GMAIL_USERNAME=$env:GMAIL_APP_PASSWORD=$null;" ^
  "$env:SPRING_PROFILES_ACTIVE=$env:SPRING_PROFILES_INCLUDE=$env:ATLAS_PASSWORD_ENCODED=$null;" ^
  "if ((Read-Selection 'Database [1] Local demo  [2] Shared MongoDB Atlas') -eq '1') {" ^
  "  $profileName='demo'; Write-Host 'Local / ntou_marketplace_demo'" ^
  "} else {" ^
  "  $profileName='atlas'; Write-Host 'Atlas / ntou_marketplace_dev';" ^
  "  $env:ATLAS_DB_USER=(Read-Host 'Atlas database username').Trim();" ^
  "  if ($env:ATLAS_DB_USER -notmatch '^[a-zA-Z0-9_.-]+$') { throw 'Invalid Atlas username.' };" ^
  "  $env:ATLAS_PASSWORD_ENCODED=[Uri]::EscapeDataString((Read-Secret 'Atlas database password'))" ^
  "};" ^
  "if ((Read-Selection 'Email [1] Gmail verification  [2] Existing accounts only') -eq '1') {" ^
  "  $env:GMAIL_USERNAME=(Read-Host 'Gmail address').Trim();" ^
  "  $env:GMAIL_APP_PASSWORD=(Read-Secret '16-character Gmail app password').Replace(' ','');" ^
  "  if (!$env:GMAIL_USERNAME -or $env:GMAIL_APP_PASSWORD.Length -ne 16) { throw 'Check Gmail address and app password.' };" ^
  "  Write-Host 'http://localhost:8080/register.html'" ^
  "} else { Write-Host 'http://localhost:8080/login.html' };" ^
  "& .\mvnw.cmd spring-boot:run ('-Dspring-boot.run.profiles=' + $profileName); exit $LASTEXITCODE"
set "status=%errorlevel%"
pause
exit /b %status%
