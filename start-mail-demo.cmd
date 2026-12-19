@echo off
setlocal
cd /d "%~dp0backend"
powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; $env:GMAIL_USERNAME=(Read-Host 'Gmail address').Trim(); $secret=Read-Host 'Gmail app password' -AsSecureString; try { $env:GMAIL_APP_PASSWORD=([System.Net.NetworkCredential]::new('', $secret)).Password.Replace(' ',''); if (!$env:GMAIL_USERNAME -or $env:GMAIL_APP_PASSWORD.Length -ne 16) { throw 'Enter Gmail address and a 16-character app password.' }; Write-Host 'http://localhost:8080/register.html'; & .\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=demo' } finally { $env:GMAIL_APP_PASSWORD=$null; $secret.Dispose() }"
pause
