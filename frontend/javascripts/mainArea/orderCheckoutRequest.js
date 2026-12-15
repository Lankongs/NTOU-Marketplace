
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


/**
 * 將買家已確認的後端試算價格，
 * 加入正式下單請求。
 *
 * baseRequest：尚未加入確認價格的請求
 * preview：後端正式預覽 API 的回應
 *
 * 注意：
 * 只產生新的請求物件，不修改原本資料。
 */
export function buildConfirmedCreateOrderRequest(
    baseRequest,
    preview
) {
    if (
        !Array.isArray(baseRequest?.groups) ||
        !Array.isArray(preview?.groups) ||
        baseRequest.groups.length !== preview.groups.length ||
        baseRequest.groups.length === 0
    ) {
        throw new Error(
            '結帳預覽與訂單群組不一致，請重新試算。'
        );
    }

    const groups = baseRequest.groups.map(
        (group, index) => {
            const previewGroup = preview.groups[index];

            // 保留安全比對，但明確指出真正失敗的欄位，方便排查部署版本。
            if (!previewGroup) {
                throw new Error(`結帳預覽缺少第 ${index + 1} 位賣家的資料，請重新試算。`);
            }
            if (group.shippingCode !== previewGroup.shippingCode) {
                throw new Error(
                    `第 ${index + 1} 位賣家的配送方式不一致（請求：${group.shippingCode}；預覽：${previewGroup.shippingCode}），請重新試算。`
                );
            }
            if (!Array.isArray(group.items)) {
                throw new Error(`第 ${index + 1} 位賣家的結帳請求缺少商品清單。`);
            }
            if (!Array.isArray(previewGroup.items)) {
                throw new Error(
                    `第 ${index + 1} 位賣家的後端預覽缺少 items 商品明細。請確認 Spring Boot 已載入最新版 orderCheckoutPreviewApi.js。`
                );
            }
            if (group.items.length !== previewGroup.items.length) {
                throw new Error(
                    `第 ${index + 1} 位賣家的商品筆數不一致（請求：${group.items.length}；預覽：${previewGroup.items.length}），請重新試算。`
                );
            }

            const shippingFee = previewGroup.shippingFee;

            if (
                !Number.isSafeInteger(shippingFee) ||
                shippingFee < 0
            ) {
                throw new Error(
                    '無法確認後端正式運費。'
                );
            }

            const seenProductIds = new Set();

            const items = group.items.map((item, itemIndex) => {
                const previewItem =
                    previewGroup.items[itemIndex];

                if (
                    !previewItem ||
                    String(item.productId) !==
                        String(previewItem.productId) ||
                    item.quantity !== previewItem.quantity ||
                    seenProductIds.has(String(item.productId))
                ) {
                    throw new Error(
                        '預覽商品或數量不一致，請重新試算。'
                    );
                }

                seenProductIds.add(String(item.productId));

                const unitPrice = previewItem.unitPrice;

                if (
                    !Number.isSafeInteger(unitPrice) ||
                    unitPrice < 0
                ) {
                    throw new Error(
                        '無法確認商品的最新單價。'
                    );
                }

                return {
                    ...item,
                    confirmedUnitPrice: unitPrice
                };
            });

            const subtotal = items.reduce(
                (sum, item) =>
                    sum + item.confirmedUnitPrice * item.quantity,
                0
            );

            if (
                !Number.isSafeInteger(subtotal) ||
                subtotal !== previewGroup.subtotal ||
                subtotal + shippingFee !== previewGroup.totalAmount
            ) {
                throw new Error(
                    '後端預覽金額計算不一致，請重新試算。'
                );
            }

            return {
                ...group,
                items,
                confirmedShippingFee: shippingFee
            };
        }
    );

    const totalAmount = groups.reduce(
        (sum, group) =>
            sum + group.items.reduce(
                (itemTotal, item) =>
                    itemTotal +
                    item.confirmedUnitPrice * item.quantity,
                0
            ) + group.confirmedShippingFee,
        0
    );

    if (
        !Number.isSafeInteger(totalAmount) ||
        totalAmount !== preview.totalAmount
    ) {
        throw new Error(
            '結帳總金額不一致，請重新試算。'
        );
    }

    return { groups };
}


/**
 * 確認舊 UUID 的原始價格，與後端最新預覽一致。
 * 價格不同時不能使用原請求直接下單。
 */
export function assertConfirmedPricesUnchanged(
    originalRequest,
    latestPreview
) {
    // 重新使用既有的預覽驗證邏輯
    const latestRequest = buildConfirmedCreateOrderRequest(
        originalRequest,
        latestPreview
    );

    for (let i = 0; i < originalRequest.groups.length; i++) {
        const originalGroup = originalRequest.groups[i];
        const latestGroup = latestRequest.groups[i];

        if (
            !Number.isSafeInteger(
                originalGroup.confirmedShippingFee
            ) ||
            originalGroup.confirmedShippingFee < 0 ||
            originalGroup.confirmedShippingFee !==
                latestGroup.confirmedShippingFee
        ) {
            throw new Error(
                '運費已變動，不能直接重試舊訂單，請重新確認結帳。'
            );
        }

        for (let j = 0; j < originalGroup.items.length; j++) {
            const originalItem = originalGroup.items[j];
            const latestItem = latestGroup.items[j];

            if (
                !Number.isSafeInteger(
                    originalItem.confirmedUnitPrice
                ) ||
                originalItem.confirmedUnitPrice < 0 ||
                originalItem.confirmedUnitPrice !==
                    latestItem.confirmedUnitPrice
            ) {
                throw new Error(
                    '商品單價已變動，不能直接重試舊訂單。'
                );
            }
        }
    }

    return true;
}
