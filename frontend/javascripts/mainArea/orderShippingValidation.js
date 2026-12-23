
/**
 * 前端配送資訊驗證。
 *
 * 依照後端 OrderShippingInfoValidator.java
 * 的目前規則進行檢查。
 *
 * 此檔案不呼叫任何 API。
 */

const REQUIRED_FIELDS = {
    meet: [
        "meetingPlace",
        "meetingTime"
    ],

    seven: [
        "storeName",
        "storeCode",
        "storeAddress",
        "recipientName",
        "phone"
    ],

    family: [
        "storeName",
        "storeCode",
        "storeAddress",
        "recipientName",
        "phone"
    ],

    post: [
        "recipientName",
        "phone",
        "postalCode",
        "address"
    ]
};

const FIELD_NAMES = {
    meetingPlace: "面交地點",
    meetingTime: "面交時間",
    storeName: "門市名稱",
    storeCode: "門市店號",
    storeAddress: "門市地址",
    recipientName: "收件人姓名",
    phone: "聯絡電話",
    postalCode: "郵遞區號",
    address: "完整收件地址"
};

/**
 * 檢查配送方式與配送資料。
 *
 * 驗證成功：回傳 true。
 * 驗證失敗：拋出 Error。
 */
export function validateOrderShippingInfo(
    shippingCode,
    shippingInfo
) {
    const requiredFields =
        REQUIRED_FIELDS[shippingCode];

    if (!requiredFields) {
        throw new Error("不支援的配送方式");
    }

    if (
        shippingInfo === null ||
        typeof shippingInfo !== "object" ||
        Array.isArray(shippingInfo)
    ) {
        throw new Error("配送資訊格式不正確");
    }

    // 檢查所有傳入的欄位
    for (
        const [key, value] of
        Object.entries(shippingInfo)
    ) {
        if (
            !key.trim() ||
            typeof value !== "string"
        ) {
            throw new Error(
                "配送資訊格式不正確"
            );
        }

        // JavaScript 的 string.length 與
        // Java String.length 都計算 UTF-16 單位。
        if (value.length > 200) {
            throw new Error(
                `${FIELD_NAMES[key] || key}不能超過 200 個字元`
            );
        }
    }

    // 檢查指定配送方式的必填欄位
    for (const field of requiredFields) {
        const value = shippingInfo[field];

        if (
            typeof value !== "string" ||
            !value.trim()
        ) {
            throw new Error(
                `請填寫${FIELD_NAMES[field] || field}`
            );
        }
    }


    // 第四步：檢查配送資料格式

    // 郵寄與超商取貨都需要驗證手機
    if (
        shippingCode === "seven" ||
        shippingCode === "family" ||
        shippingCode === "post"
    ) {
        const phone = shippingInfo.phone;

        if (!/^09\d{8}$/.test(phone)) {
            throw new Error(
                "手機號碼格式不正確，請輸入09開頭的10位數字"
            );
        }
    }

    // 郵寄：檢查郵遞區號
    if (shippingCode === "post") {
        const postalCode = shippingInfo.postalCode;

        if (!/^\d{3}(\d{2,3})?$/.test(postalCode)) {
            throw new Error(
                "郵遞區號格式不正確，請輸入3、5或6位數字"
            );
        }
    }

    // 超商取貨：檢查門市店號
    if (
        shippingCode === "seven" ||
        shippingCode === "family"
    ) {
        const storeCode = shippingInfo.storeCode;

        if (!/^\d+$/.test(storeCode)) {
            throw new Error(
                "門市店號格式不正確，請輸入數字"
            );
        }
    }

    // 面交：檢查日期時間格式與真實日期
    if (shippingCode === "meet") {
        const meetingTime = shippingInfo.meetingTime;
        const normalized = meetingTime.replace("T", " ");

        const match = normalized.match(
            /^(\d{4})-(\d{2})-(\d{2}) (\d{2}):(\d{2})$/
        );

        if (!match) {
            throw new Error("面交時間格式不正確");
        }

        const [, y, m, d, h, min] = match.map(Number);

        const date = new Date(0);
        date.setUTCFullYear(y, m - 1, d);
        date.setUTCHours(h, min, 0, 0);

        if (
            date.getUTCFullYear() !== y ||
            date.getUTCMonth() !== m - 1 ||
            date.getUTCDate() !== d ||
            date.getUTCHours() !== h ||
            date.getUTCMinutes() !== min
        ) {
            throw new Error("面交時間格式不正確");
        }
    }


    return true;
}
