
package com.NTOUMarketplace.backend.order;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

public class OrderShippingInfoValidatorTest {

    private OrderShippingInfoValidator validator;

    // 每次測試前建立 Validator
    @BeforeEach
    void setUp() {
        validator = new OrderShippingInfoValidator();
    }

    // 測試 1：完整的面交資訊應通過
    @Test
    void validMeetInfoShouldPass() {

        Map<String, String> info = Map.of(
                "meetingPlace", "海大圖書館",
                "meetingTime", "2026-12-10 15:00"
        );

        assertDoesNotThrow(() ->
                validator.validate("meet", info));
    }

    // 測試 2：面交缺少時間應被拒絕
    @Test
    void missingMeetingTimeShouldFail() {

        Map<String, String> info = Map.of(
                "meetingPlace", "海大圖書館"
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> validator.validate("meet", info)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }

    // 測試 3：完整的超商取貨資訊應通過
    @Test
    void validStoreInfoShouldPass() {

        Map<String, String> info = Map.of(
                "storeName", "海大門市",
                "storeCode", "123456",
                "storeAddress", "基隆市測試地址",
                "recipientName", "測試買家",
                "phone", "0912345678"
        );

        assertDoesNotThrow(() ->
                validator.validate("seven", info));

        assertDoesNotThrow(() ->
                validator.validate("family", info));
    }

    // 測試 4：超商取貨缺少收件電話應被拒絕
    @Test
    void missingPhoneShouldFail() {

        Map<String, String> info = Map.of(
                "storeName", "海大門市",
                "storeCode", "123456",
                "storeAddress", "基隆市測試地址",
                "recipientName", "測試買家"
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> validator.validate("seven", info)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }

    // 測試 5：完整的郵寄資訊應通過
    @Test
    void validPostInfoShouldPass() {

        Map<String, String> info = Map.of(
                "recipientName", "測試買家",
                "phone", "0912345678",
                "postalCode", "202",
                "address", "基隆市測試地址"
        );

        assertDoesNotThrow(() ->
                validator.validate("post", info));
    }

    // 測試 6：空白地址應被拒絕
    @Test
    void blankAddressShouldFail() {

        Map<String, String> info = Map.of(
                "recipientName", "測試買家",
                "phone", "0912345678",
                "postalCode", "202",
                "address", "   "
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> validator.validate("post", info)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }

    // 測試 7：未知配送方式應被拒絕
    @Test
    void unknownShippingCodeShouldFail() {

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> validator.validate(
                        "drone", Map.of())
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }

    // 測試 8：沒有配送資訊應被拒絕
    @Test
    void nullShippingInfoShouldFail() {

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> validator.validate(
                        "meet", null)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }


    // 測試 9：錯誤手機號碼應被拒絕
    @Test
    void invalidPhoneShouldFail() {

        Map<String, String> info = Map.of(
                "recipientName", "測試買家",
                "phone", "abcdefgh",
                "postalCode", "202",
                "address", "基隆市測試地址"
        );

        assertThrows(
                ResponseStatusException.class,
                () -> validator.validate("post", info)
        );
    }

    // 測試 10：錯誤郵遞區號應被拒絕
    @Test
    void invalidPostalCodeShouldFail() {

        Map<String, String> info = Map.of(
                "recipientName", "測試買家",
                "phone", "0912345678",
                "postalCode", "abc",
                "address", "基隆市測試地址"
        );

        assertThrows(
                ResponseStatusException.class,
                () -> validator.validate("post", info)
        );
    }

    // 測試 11：面交時間格式錯誤應被拒絕
    @Test
    void invalidMeetingTimeShouldFail() {

        Map<String, String> info = Map.of(
                "meetingPlace", "海大圖書館",
                "meetingTime", "hello"
        );

        assertThrows(
                ResponseStatusException.class,
                () -> validator.validate("meet", info)
        );
    }

    // 測試 12：超商店號包含字母應被拒絕
    @Test
    void invalidStoreCodeShouldFail() {

        Map<String, String> info = Map.of(
                "storeName", "海大門市",
                "storeCode", "abc123",
                "storeAddress", "基隆市測試地址",
                "recipientName", "測試買家",
                "phone", "0912345678"
        );

        assertThrows(
                ResponseStatusException.class,
                () -> validator.validate("seven", info)
        );
    }

    // 測試 13：五位郵遞區號應通過
    @Test
    void fiveDigitPostalCodeShouldPass() {

        Map<String, String> info = Map.of(
                "recipientName", "測試買家",
                "phone", "0912345678",
                "postalCode", "20241",
                "address", "基隆市測試地址"
        );

        assertDoesNotThrow(() ->
                validator.validate("post", info)
        );
    }

}
