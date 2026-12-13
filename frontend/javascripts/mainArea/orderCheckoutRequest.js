
/**
 * 將結帳頁的賣家群組轉換成
 * 後端 CreateOrderRequest 所需要的格式。
 *
 * 只整理、驗證資料。
 * 不呼叫 API、不建立訂單、不修改庫存。
 */

import {validateOrderShippingInfo} from "./orderShippingValidation.js";

const VALID_SHIPPING_CODES = new Set([
    "meet",
    "seven",
    "family",
    "post"
]);

function requiredString(value, fieldName) {
    if (
        typeof value !== "string" ||
        !value.trim()
    ) {
        throw new Error(
            `${fieldName} 不可空白`
        );
    }

    return value.trim();
}

/**
 * 轉換單筆購買商品。
 *
 * 後端只需要：
 * productId、quantity
 */
function buildItem(item) {
    if (
        !item ||
        typeof item !== "object" ||
        Array.isArray(item)
    ) {
        throw new Error("商品資料格式不正確");
    }

    const productId = requiredString(
        item.productId,
        "商品 ID"
    );

    // 不允許把前端內建範例商品送到正式 API
    if (/^demo-/i.test(productId)) {
        throw new Error(
            "示範商品不能建立正式訂單"
        );
    }

    const quantity = Number(item.quantity);

    if (
        !Number.isSafeInteger(quantity) ||
        quantity < 1
    ) {
        throw new Error(
            `商品 ${productId} 的購買數量不正確`
        );
    }

    return {
        productId,
        quantity
    };
}

/**
 * 將配送表單轉換成 Map<String, String>。
 *
 * 後端會進一步確認配送資訊是否完整。
 */
function buildShippingInfo(info) {
    if (
        info === null ||
        typeof info !== "object" ||
        Array.isArray(info)
    ) {
        throw new Error(
            "配送資訊格式不正確"
        );
    }

    const result = {};

    for (const [key, value] of Object.entries(info)) {
        if (
            typeof key !== "string" ||
            !key.trim() ||
            typeof value !== "string"
        ) {
            throw new Error(
                "配送資訊必須使用文字欄位"
            );
        }

        // 防止把特殊物件屬性混入一般資料
        if (
            key === "__proto__" ||
            key === "constructor" ||
            key === "prototype"
        ) {
            throw new Error(
                "配送資訊包含不允許的欄位"
            );
        }

        Object.defineProperty(result, key, {
            value: value.trim(),
            enumerable: true,
            writable: true,
            configurable: true
        });
    }

    return result;
}


/**
 * 轉換單一賣家群組。
 */
function buildGroup(group) {
    if (
        !group ||
        typeof group !== "object" ||
        Array.isArray(group)
    ) {
        throw new Error(
            "賣家訂單資料格式不正確"
        );
    }

    if (
        !Array.isArray(group.items) ||
        group.items.length === 0
    ) {
        throw new Error(
            "賣家訂單不能沒有商品"
        );
    }

    const shippingCode = requiredString(
        group.shippingCode,
        "配送方式"
    );

    if (!VALID_SHIPPING_CODES.has(shippingCode)) {
        throw new Error(
            `不支援的配送方式：${shippingCode}`
        );
    }

    const shippingInfo = buildShippingInfo(
        group.shippingInfo
    );

    // 檢查是否符合後端的配送資訊規則
    validateOrderShippingInfo(
        shippingCode,
        shippingInfo
    );

    return {
        items: group.items.map(buildItem),
        shippingCode,
        shippingInfo
    };
}


/**
 * 建立後端 CreateOrderRequest。
 *
 * 傳入：
 * [
 *   {
 *     items: [...],
 *     shippingCode: "seven",
 *     shippingInfo: {...}
 *   }
 * ]
 *
 * 回傳：
 * {
 *   groups: [...]
 * }
 */
export function buildCreateOrderRequest(groups) {
    if (
        !Array.isArray(groups) ||
        groups.length === 0
    ) {
        throw new Error(
            "目前沒有可以結帳的商品"
        );
    }

    return {
        groups: groups.map(buildGroup)
    };
}


/**
 * 建立即時金額試算請求。
 *
 * 與正式結帳不同：
 * 不需要先填寫收件人、門市、面交時間等資料。
 *
 * 商品與配送方式仍必須合法。
 */
export function buildEstimateOrderRequest(groups) {
    if (!Array.isArray(groups) || groups.length === 0) {
        throw new Error('目前沒有可以試算的商品');
    }

    return {
        groups: groups.map(group => {
            if (
                !group ||
                typeof group !== 'object' ||
                Array.isArray(group)
            ) {
                throw new Error('賣家訂單資料格式不正確');
            }

            if (
                !Array.isArray(group.items) ||
                group.items.length === 0
            ) {
                throw new Error('賣家訂單不能沒有商品');
            }

            const shippingCode = requiredString(
                group.shippingCode,
                '配送方式'
            );

            if (!VALID_SHIPPING_CODES.has(shippingCode)) {
                throw new Error(
                    `不支援的配送方式：${shippingCode}`
                );
            }

            return {
                items: group.items.map(buildItem),
                shippingCode,
                shippingInfo: {}
            };
        })
    };
}
