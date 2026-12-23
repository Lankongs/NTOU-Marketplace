#!/usr/bin/env bash
set -e
cd "$(dirname "$0")/backend"

read_selection() {
  while true; do
    read -r -p "$1" selection || exit 1
    case "$selection" in
      1|2) return ;;
      *) echo '請輸入 1 或 2。' ;;
    esac
  done
}

# Encode UTF-8 bytes without sending the password to an external command.
encode_password() {
  local LC_ALL=C i byte
  ATLAS_PASSWORD_ENCODED=''
  for ((i=0; i<${#password}; i++)); do
    byte=${password:i:1}
    case "$byte" in
      [a-zA-Z0-9.~_-]) ATLAS_PASSWORD_ENCODED+="$byte" ;;
      *) printf -v byte '%%%02X' "'$byte"; ATLAS_PASSWORD_ENCODED+="$byte" ;;
    esac
  done
  export ATLAS_PASSWORD_ENCODED
}

unset SPRING_MONGODB_URI SPRING_MONGODB_DATABASE MONGODB_URI MONGODB_DEMO_URI
unset SPRING_MAIL_USERNAME SPRING_MAIL_PASSWORD GMAIL_USERNAME GMAIL_APP_PASSWORD
unset SPRING_PROFILES_ACTIVE SPRING_PROFILES_INCLUDE ATLAS_PASSWORD_ENCODED
echo 'NTOU Marketplace'
read_selection '資料庫 [1] 本機 MongoDB  [2] 共用 MongoDB Atlas：'
if [[ $selection == 1 ]]; then
  profile=demo
  echo '本機 / ntou_marketplace_demo'
else
  profile=atlas
  echo 'Atlas / ntou_marketplace_dev'
  read -r -p 'Atlas 資料庫帳號：' ATLAS_DB_USER
  if [[ ! $ATLAS_DB_USER =~ ^[a-zA-Z0-9_.-]+$ ]]; then echo '請確認 Atlas 帳號。' >&2; exit 1; fi
  export ATLAS_DB_USER
  IFS= read -rs -p 'Atlas 資料庫密碼：' password
  echo
  if [[ -z $password ]]; then echo '密碼不得為空。' >&2; exit 1; fi
  encode_password
  unset password
fi

read_selection '寄信 [1] 啟用 Gmail 註冊驗證  [2] 僅供既有會員登入：'
if [[ $selection == 1 ]]; then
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
else
  echo 'http://localhost:8080/login.html'
fi
exec sh ./mvnw spring-boot:run "-Dspring-boot.run.profiles=$profile"
