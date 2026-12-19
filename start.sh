#!/usr/bin/env bash
set -e
cd "$(dirname "$0")/backend"

echo 'NTOU Marketplace'
echo '1. 啟用 Gmail 驗證，可註冊新會員'
echo '2. 不啟用寄信，僅供既有會員登入'
args=(spring-boot:run -Dspring-boot.run.profiles=demo)
while true; do
  read -r -p '請選擇 [1/2]：' mode
  case "$mode" in
    1)
      read -r -p '寄件 Gmail：' GMAIL_USERNAME
      read -rs -p '16 碼 Gmail 應用程式密碼：' GMAIL_APP_PASSWORD
      echo
      GMAIL_APP_PASSWORD=${GMAIL_APP_PASSWORD// /}
      if [[ -z "$GMAIL_USERNAME" || ${#GMAIL_APP_PASSWORD} -ne 16 ]]; then
        echo '請確認 Gmail 和應用程式密碼。' >&2
        exit 1
      fi
      export GMAIL_USERNAME GMAIL_APP_PASSWORD
      echo 'http://localhost:8080/register.html'
      break ;;
    2)
      args+=('-Dspring-boot.run.jvmArguments=-Dspring.mail.username= -Dspring.mail.password=')
      echo 'http://localhost:8080/login.html'
      break ;;
    *) echo '請輸入 1 或 2。' ;;
  esac
done
exec sh ./mvnw "${args[@]}"
