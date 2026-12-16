package com.NTOUMarketplace.backend.report;

import java.util.Map;
import com.NTOUMarketplace.backend.admin.AdminReportController;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(assignableTypes={ReportController.class, AdminReportController.class})
public class ReportErrors {
    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<?> duplicate() {
        return ResponseEntity.status(409).body(Map.of("message", "已有待審案件或操作已完成。"));
    }

    @ExceptionHandler(com.mongodb.MongoException.class)
    ResponseEntity<?> concurrentWrite(com.mongodb.MongoException ex) {
        if (ex.getCode() == 112 || ex.hasErrorLabel("TransientTransactionError")) {
            return ResponseEntity.status(409).body(Map.of("message", "交易狀態已改變，請重新查詢。"));
        }
        return ResponseEntity.status(503).body(Map.of("message", "暫時無法確認結果，請重新查詢。"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> error(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message",
                ex.getReason() == null ? "無法存取此資料。" : ex.getReason()));
    }
}
