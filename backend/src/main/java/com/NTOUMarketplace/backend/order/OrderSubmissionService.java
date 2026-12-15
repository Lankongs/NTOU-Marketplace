
package com.NTOUMarketplace.backend.order;

import java.util.UUID;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderSubmissionService {

    private final OrderSubmissionRepository repository;

    // Spring Boot 自動提供 Repository
    public OrderSubmissionService(
            OrderSubmissionRepository repository) {

        this.repository = repository;
    }

    // 驗證前端傳來的 requestKey 是否為標準 UUID
    public void validateRequestKey(String requestKey) {

        if (requestKey == null || requestKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "缺少結帳請求識別碼");
        }

        try {
            UUID uuid = UUID.fromString(requestKey);

            // 要求完整且標準的 UUID 格式
            if (!uuid.toString().equals(requestKey)) {
                throw new IllegalArgumentException(
                        "UUID 格式不正確");
            }

        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "結帳請求識別碼格式不正確");
        }
    }

    // 建立一次新的結帳提交紀錄
    // 未來必須與扣庫存及建立訂單放在同一個 Transaction
    public OrderSubmission reserve(
            Long buyerId,
            String requestKey) {

        // 檢查買家身分
        if (buyerId == null || buyerId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入");
        }

        // 檢查 requestKey
        validateRequestKey(requestKey);

        OrderSubmission submission =
                OrderSubmission.create(buyerId, requestKey);

        try {
            // insert 不會覆蓋已存在的提交紀錄
            return repository.insert(submission);

        } catch (DuplicateKeyException ex) {

            // 代表相同買家的相同請求已被提交
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "此筆結帳請求已經提交，請勿重複下單");
        }
    }


    // 根據買家 ID 與結帳 UUID 查詢提交紀錄
    // 僅供查詢，不會建立訂單或修改庫存
    public Optional<OrderSubmission> findByBuyerAndRequestKey(
            Long buyerId,
            String requestKey) {

        if (buyerId == null || buyerId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入"
            );
        }

        // 沿用原本 UUID 格式驗證
        validateRequestKey(requestKey);

        // 使用買家 ID + UUID 查詢，避免讀取別人的紀錄
        return repository
                .findById(buyerId + ":" + requestKey)
                .filter(submission ->
                        buyerId.equals(submission.getBuyerId())
                        && requestKey.equals(submission.getRequestKey())
                );
    }

}
