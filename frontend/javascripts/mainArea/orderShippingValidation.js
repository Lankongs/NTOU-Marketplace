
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

    return true;
}
