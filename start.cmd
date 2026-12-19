@echo off
setlocal
cd /d "%~dp0backend" || exit /b 1
echo NTOU Marketplace
echo 1. Enable Gmail verification for new registrations
echo 2. Start without email ^(existing accounts only^)
choice /c 12 /n /m "Select [1/2]: "
if errorlevel 3 exit /b 1
if errorlevel 2 goto offline
if not errorlevel 1 exit /b 1

echo http://localhost:8080/register.html
powershell.exe -NoProfile -Command ^
  "$ErrorActionPreference='Stop';" ^
  "$env:GMAIL_USERNAME=(Read-Host 'Gmail address').Trim();" ^
  "$secret=Read-Host '16-character Gmail app password' -AsSecureString;" ^
  "try {" ^
  "  $env:GMAIL_APP_PASSWORD=([System.Net.NetworkCredential]::new('', $secret)).Password.Replace(' ','');" ^
  "  if (!$env:GMAIL_USERNAME -or $env:GMAIL_APP_PASSWORD.Length -ne 16) { throw 'Check Gmail address and app password.' };" ^
  "  & .\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=demo'; exit $LASTEXITCODE" ^
  "} finally { $env:GMAIL_APP_PASSWORD=$null; $secret.Dispose() }"
goto done

:offline
echo http://localhost:8080/login.html
call mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=demo "-Dspring-boot.run.jvmArguments=-Dspring.mail.username= -Dspring.mail.password="

:done
set "status=%errorlevel%"
pause
exit /b %status%
