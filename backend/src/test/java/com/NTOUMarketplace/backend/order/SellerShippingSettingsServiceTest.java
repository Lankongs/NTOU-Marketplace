
package com.NTOUMarketplace.backend.order;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class SellerShippingSettingsServiceTest {

    private SellerShippingSettingsRepository repository;
    private SellerShippingSettingsService service;

    // 每次測試前建立假的 Repository，不連接 MongoDB
    @BeforeEach
    void setUp() {
        repository = mock(SellerShippingSettingsRepository.class);
        service = new SellerShippingSettingsService(repository);
    }

    // 測試 1：正常運費可以成功儲存
    @Test
    void validFeesShouldSave() {

        Map<String, Integer> fees = Map.of(
                "meet", 0,
                "seven", 60,
                "family", 65,
                "post", 80
        );

        // 模擬 Repository 儲存成功，回傳原本的物件
        when(repository.save(any(SellerShippingSettings.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        SellerShippingSettings result =
                service.saveFees(1001L, fees);

        assertEquals(1001L, result.getSellerId());
        assertEquals(fees, result.getFees());

        // 確認 Repository 的 save() 確實被呼叫一次
        verify(repository, times(1))
                .save(any(SellerShippingSettings.class));
    }

    // 測試 2：負數運費不能儲存
    @Test
    void negativeFeeShouldFail() {

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.saveFees(
                        1001L, Map.of("seven", -50))
        );

        assertEquals(HttpStatus.BAD_REQUEST,
                exception.getStatusCode());

        // 資料不合法，不能執行儲存
        verify(repository, never())
                .save(any(SellerShippingSettings.class));
    }

    // 測試 3：未知配送方式不能儲存
    @Test
    void unknownShippingMethodShouldFail() {

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.saveFees(
                        1001L, Map.of("drone", 100))
        );

        assertEquals(HttpStatus.BAD_REQUEST,
                exception.getStatusCode());

        verify(repository, never())
                .save(any(SellerShippingSettings.class));
    }

    // 測試 4：正常取得已設定的運費
    @Test
    void shouldReturnCorrectShippingFee() {

        SellerShippingSettings settings =
                new SellerShippingSettings(
                        1001L,
                        Map.of("meet", 0, "seven", 60)
                );

        when(repository.findById(1001L))
                .thenReturn(Optional.of(settings));

        int fee = service.getShippingFee(1001L, "seven");

        assertEquals(60, fee);
    }

    @Test void defaultsApplyWithoutWritingSettings() {
        when(repository.findById(1001L)).thenReturn(Optional.empty());
        assertEquals(Map.of("meet",0,"seven",36,"family",36,"post",90), service.getFees(1001L));
        assertEquals(36, service.getShippingFee(1001L, "seven"));
        verify(repository, never()).save(any(SellerShippingSettings.class));
    }

    @Test void partialSettingsKeepCustomAndFreeShipping() {
        when(repository.findById(1001L)).thenReturn(Optional.of(
                new SellerShippingSettings(1001L, Map.of("seven",0,"family",50,"meet",10))));
        assertEquals(Map.of("meet",0,"seven",0,"family",50,"post",90),service.getFees(1001L));
    }
}
