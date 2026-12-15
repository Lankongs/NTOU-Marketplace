
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class OrderShippingInfoValidator {

    // 系統目前支援的配送方式
    private static final Set<String> ALLOWED_SHIPPING_METHODS =
            Set.of("meet", "seven", "family", "post");

    // 面交需要的欄位
    private static final List<String> MEET_FIELDS =
            List.of("meetingPlace", "meetingTime");

    // 超商取貨需要的欄位
    private static final List<String> STORE_FIELDS =
            List.of(
                    "storeName",
                    "storeCode",
                    "storeAddress",
                    "recipientName",
                    "phone"
            );

    // 郵寄需要的欄位
    private static final List<String> POST_FIELDS =
            List.of(
                    "recipientName",
                    "phone",
                    "postalCode",
                    "address"
            );

    // 驗證一張訂單的配送資訊
    public void validate(
            String shippingCode,
            Map<String, String> shippingInfo) {

        // 第一步：確認配送方式是否合法
        if (shippingCode == null
                || !ALLOWED_SHIPPING_METHODS.contains(shippingCode)) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "不支援的配送方式"
            );
        }

        // 第二步：確認有提供配送資訊
        if (shippingInfo == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "配送資訊不可為空"
            );
        }

        // 第三步：檢查所有傳入欄位的值是否合理
        for (Map.Entry<String, String> entry
                : shippingInfo.entrySet()) {

            String key = entry.getKey();
            String value = entry.getValue();

            // 不接受空白欄位名稱或 null
            if (key == null || key.isBlank() || value == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "配送資訊格式不正確"
                );
            }

            // 限制欄位內容長度
            if (value.length() > 200) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "配送資訊內容過長"
                );
            }
        }

        
        // 第四步：依配送方式檢查必填欄位和格式
        switch (shippingCode) {

            case "meet":
                validateRequiredFields(
                        shippingInfo, MEET_FIELDS);

                validateMeetingTime(
                        shippingInfo.get("meetingTime"));
                break;

            case "seven":
            case "family":
                validateRequiredFields(
                        shippingInfo, STORE_FIELDS);

                validatePhone(
                        shippingInfo.get("phone"));

                validateStoreCode(
                        shippingInfo.get("storeCode"));
                break;

            case "post":
                validateRequiredFields(
                        shippingInfo, POST_FIELDS);

                validatePhone(
                        shippingInfo.get("phone"));

                validatePostalCode(
                        shippingInfo.get("postalCode"));
                break;

            default:
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "不支援的配送方式"
                );
        }

    }

    // 檢查必填欄位是否存在，而且不是空白
    private void validateRequiredFields(
            Map<String, String> shippingInfo,
            List<String> requiredFields) {

        for (String field : requiredFields) {

            String value = shippingInfo.get(field);

            if (value == null || value.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "缺少必要配送資訊：" + field
                );
            }
        }
    }


    // 驗證台灣手機號碼格式
    private void validatePhone(String phone) {

        if (!phone.matches("09\\d{8}")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "手機號碼格式不正確，請輸入09開頭的10位數字"
            );
        }
    }

    // 驗證郵遞區號格式
    private void validatePostalCode(String postalCode) {

        if (!postalCode.matches("\\d{3}(\\d{2,3})?")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "郵遞區號格式不正確，請輸入3、5或6位數字"
            );
        }
    }

    // 驗證超商門市店號
    private void validateStoreCode(String storeCode) {

        if (!storeCode.matches("\\d+")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "門市店號格式不正確，請輸入數字"
            );
        }
    }

    // 驗證面交時間格式
    private void validateMeetingTime(String meetingTime) {

        // 接受前端 datetime-local 的 T，
        // 也接受 checkout.js 轉換後的空格。
        String normalized = meetingTime.replace('T', ' ');

        DateTimeFormatter formatter =
                DateTimeFormatter
                        .ofPattern("uuuu-MM-dd HH:mm")
                        .withResolverStyle(ResolverStyle.STRICT);

        try {
            LocalDateTime.parse(normalized, formatter);

        } catch (DateTimeParseException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "面交時間格式不正確",
                    ex
            );
        }
    }

}
