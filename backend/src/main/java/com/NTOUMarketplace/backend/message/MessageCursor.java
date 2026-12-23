package com.NTOUMarketplace.backend.message;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

// 時間相同時再比對 ID，避免分頁跳過同毫秒的訊息
record MessageCursor(Instant sentAt, String id) {
    static MessageCursor from(Message message) {
        return new MessageCursor(message.getSentAt(), message.getId());
    }

    String encode() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            (sentAt.toEpochMilli() + "|" + id).getBytes(StandardCharsets.UTF_8));
    }

    static MessageCursor parse(String value) {
        if (value == null) return null;
        try {
            if (value.length() > 256 || value.isBlank()) throw new IllegalArgumentException();
            String[] parts = new String(Base64.getUrlDecoder().decode(value),
                StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 2 || !parts[1].matches("msg:[1-9][0-9]*:[0-9a-f-]{36}")) {
                throw new IllegalArgumentException();
            }
            return new MessageCursor(Instant.ofEpochMilli(Long.parseLong(parts[0])), parts[1]);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分頁游標格式不正確。");
        }
    }
}
