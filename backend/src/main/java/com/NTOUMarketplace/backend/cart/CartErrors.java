
package com.NTOUMarketplace.backend.cart;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(assignableTypes = CartController.class)
public class CartErrors {

    // 處理購物車相關的錯誤
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleCartError(
            ResponseStatusException error) {

        String message = error.getReason();

        if (message == null || message.isBlank()) {
            message = "購物車操作失敗。";
        }

        return ResponseEntity
                .status(error.getStatusCode())
                .body(Map.of("message", message));
    }
}
