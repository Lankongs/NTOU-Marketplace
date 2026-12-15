
import test from "node:test";
import assert from "node:assert/strict";

import {
    validateOrderShippingInfo
} from "../javascripts/mainArea/orderShippingValidation.js";

const postInfo = {
    recipientName: "測試買家",
    phone: "0912345678",
    postalCode: "202",
    address: "基隆市中正區測試地址"
};

const storeInfo = {
    storeName: "海大門市",
    storeCode: "123456",
    storeAddress: "基隆市中正區測試地址",
    recipientName: "測試買家",
    phone: "0912345678"
};

// 測試 1：正常郵寄資料
test("正確郵寄資料應通過", () => {
    assert.equal(
        validateOrderShippingInfo("post", postInfo),
        true
    );
});

// 測試 2：錯誤手機號碼
test("錯誤手機號碼應拒絕", () => {
    assert.throws(() => {
        validateOrderShippingInfo("post", {
            ...postInfo,
            phone: "abcdefgh"
        });
    });
});

// 測試 3：錯誤郵遞區號
test("錯誤郵遞區號應拒絕", () => {
    assert.throws(() => {
        validateOrderShippingInfo("post", {
            ...postInfo,
            postalCode: "abc"
        });
    });
});

// 測試 4：正確五位郵遞區號
test("五位郵遞區號應通過", () => {
    assert.equal(
        validateOrderShippingInfo("post", {
            ...postInfo,
            postalCode: "20241"
        }),
        true
    );
});

// 測試 5：錯誤門市店號
test("門市店號包含英文字母應拒絕", () => {
    assert.throws(() => {
        validateOrderShippingInfo("seven", {
            ...storeInfo,
            storeCode: "abc123"
        });
    });
});

// 測試 6：正確超商資料
test("正確超商資料應通過", () => {
    assert.equal(
        validateOrderShippingInfo("family", storeInfo),
        true
    );
});

// 測試 7：錯誤面交時間
test("錯誤面交時間應拒絕", () => {
    assert.throws(() => {
        validateOrderShippingInfo("meet", {
            meetingPlace: "海大圖書館",
            meetingTime: "hello"
        });
    });
});

// 測試 8：不存在的日期
test("不存在的日期應拒絕", () => {
    assert.throws(() => {
        validateOrderShippingInfo("meet", {
            meetingPlace: "海大圖書館",
            meetingTime: "2026-02-30T15:00"
        });
    });
});

// 測試 9：正常面交時間
test("正常面交時間應通過", () => {
    assert.equal(
        validateOrderShippingInfo("meet", {
            meetingPlace: "海大圖書館",
            meetingTime: "2026-12-20T15:00"
        }),
        true
    );
});

// 測試 10：空格分隔的面交時間
test("空格分隔的面交時間應通過", () => {
    assert.equal(
        validateOrderShippingInfo("meet", {
            meetingPlace: "海大圖書館",
            meetingTime: "2026-12-20 15:00"
        }),
        true
    );
});
