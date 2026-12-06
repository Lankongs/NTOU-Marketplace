
package com.NTOUMarketplace.backend.order;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SellerShippingSettingsService {

    // 目前前端支援的四種配送方式
    private static final Set<String> ALLOWED_METHODS =
            Set.of("meet", "seven", "family", "post");

    private final SellerShippingSettingsRepository repository;

    // 由 Spring Boot 自動提供 Repository
    public SellerShippingSettingsService(
            SellerShippingSettingsRepository repository) {
        this.repository = repository;
    }

    // 查詢指定賣家的運費設定
    // 沒有設定時回傳空 Map，不代表免運費
    public Map<String, Integer> getFees(Long sellerId) {
        return repository.findById(sellerId)
                .map(SellerShippingSettings::getFees)
                .orElseGet(Map::of);
    }

    // 儲存賣家的運費設定
    // sellerId 必須由已登入會員的身分取得
    public SellerShippingSettings saveFees(
            Long sellerId, Map<String, Integer> fees) {

        if (sellerId == null || sellerId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "賣家 ID 不正確");
        }

        if (fees == null || fees.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "至少需要設定一種配送方式");
        }

        // 逐一檢查配送方式及運費
        for (Map.Entry<String, Integer> entry : fees.entrySet()) {

            String method = entry.getKey();
            Integer fee = entry.getValue();

            // 不允許未知的配送方式
            if (!ALLOWED_METHODS.contains(method)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "不支援的配送方式");
            }

            // 運費不能是 null 或負數
            if (fee == null || fee < 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "運費必須是非負整數");
            }
        }

        // 驗證通過後，才交由 Repository 儲存
        SellerShippingSettings settings =
                new SellerShippingSettings(sellerId, fees);

        return repository.save(settings);
    }

    // 正式結帳時取得賣家設定的運費
    public int getShippingFee(Long sellerId, String shippingCode) {

        if (shippingCode == null
                || !ALLOWED_METHODS.contains(shippingCode)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "配送方式不正確");
        }

        Map<String, Integer> fees = getFees(sellerId);

        Integer fee = fees.get(shippingCode);

        // 沒設定運費不能直接視為 0 元
        if (fee == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "賣家尚未設定此配送方式的運費");
        }

        if (fee < 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "賣家運費設定不正確");
        }

        return fee;
    }
}
