
/**
 * 正式結帳金額預覽 API
 *
 * 呼叫後端：
 * POST /api/orders/preview
 *
 * 後端負責計算：
 * 1. 商品小計
 * 2. 賣家設定的運費
 * 3. 各賣家訂單總額
 * 4. 整次結帳總額
 *
 * 這個 API 不建立訂單，也不扣庫存。
 */

import { post } from "../auth/api.js";

/**
 * 驗證後端回傳的金額。
 */
function validateAmount(value, fieldName) {

    if (
        !Number.isSafeInteger(value) ||
        value < 0
    ) {
        throw new Error(
            `結帳預覽回應格式錯誤：${fieldName}`
        );
    }

    return value;
}

/**
 * 檢查後端的預覽結果。
 */
export function normalizeCheckoutPreview(raw) {

    if (
        !raw ||
        typeof raw !== "object" ||
        !Array.isArray(raw.groups) ||
        raw.groups.length === 0
    ) {
        throw new Error(
            "後端未回傳有效的結帳預覽資料"
        );
    }

    const groups = raw.groups.map((group) => {

        if (
            !group ||
            typeof group !== "object" ||
            group.sellerId == null ||
            typeof group.shippingCode !== "string" ||
            !["meet", "seven", "family", "post"]
                .includes(group.shippingCode)
        ) {
            throw new Error(
                "結帳預覽的賣家資料不正確"
            );
        }

        // 正式下單會逐件比對後端單價與數量。
        // 不可在整理預覽資料時丟掉 items，否則確認結帳必定失敗。
        if (!Array.isArray(group.items) || group.items.length === 0) {
            throw new Error("結帳預覽缺少商品明細");
        }

        const productIds = new Set();
        const items = group.items.map(item => {
            if (
                !item ||
                typeof item.productId !== "string" ||
                !item.productId.trim() ||
                productIds.has(item.productId)
            ) {
                throw new Error("結帳預覽的商品資料不正確");
            }

            productIds.add(item.productId);

            const unitPrice = validateAmount(item.unitPrice, "商品單價");
            const quantity = validateAmount(item.quantity, "商品數量");
            if (quantity < 1) {
                throw new Error("結帳預覽的商品數量不正確");
            }

            return {
                productId: item.productId,
                unitPrice,
                quantity
            };
        });

        const subtotal = validateAmount(
            group.subtotal,
            "商品小計"
        );
        const itemsSubtotal = items.reduce(
            (sum, item) => sum + item.unitPrice * item.quantity,
            0
        );
        if (!Number.isSafeInteger(itemsSubtotal) || itemsSubtotal !== subtotal) {
            throw new Error("結帳預覽的商品小計不一致");
        }

        const shippingFee = validateAmount(
            group.shippingFee,
            "運費"
        );

        const totalAmount = validateAmount(
            group.totalAmount,
            "訂單總額"
        );

        if (
            subtotal + shippingFee !== totalAmount
        ) {
            throw new Error(
                "結帳預覽的訂單金額不一致"
            );
        }

        return {
            sellerId: group.sellerId,
            shippingCode: group.shippingCode,
            subtotal,
            shippingFee,
            totalAmount,
            items
        };
    });

    const totalAmount = validateAmount(
        raw.totalAmount,
        "全部訂單總額"
    );

    const calculatedTotal = groups.reduce(
        (sum, group) => sum + group.totalAmount,
        0
    );

    if (calculatedTotal !== totalAmount) {
        throw new Error(
            "結帳預覽的總金額不一致"
        );
    }

    return {
        groups,
        totalAmount
    };
}

/**
 * 向後端取得正式結帳預覽。
 *
 * request 必須符合 CreateOrderRequest：
 *
 * {
 *   groups: [
 *     {
 *       items: [{ productId, quantity }],
 *       shippingCode,
 *       shippingInfo
 *     }
 *   ]
 * }
 *
 * 使用 auth/api.js 既有的 post()：
 * 自動取得 CSRF Token。
 */
export async function fetchCheckoutPreview(request) {

    if (
        !request ||
        !Array.isArray(request.groups) ||
        request.groups.length === 0
    ) {
        throw new Error(
            "沒有可以預覽的結帳商品"
        );
    }

    const result = await post(
        "/api/orders/preview",
        request
    );

    return normalizeCheckoutPreview(result);
}


/**
 * 即時金額試算。
 *
 * 呼叫 POST /api/orders/estimate
 * 不建立訂單、不扣庫存。
 */
export async function fetchCheckoutEstimate(request) {
    if (
        !request ||
        !Array.isArray(request.groups) ||
        request.groups.length === 0
    ) {
        throw new Error(
            '沒有可以試算的結帳商品'
        );
    }

    const result = await post(
        '/api/orders/estimate',
        request
    );

    return normalizeCheckoutPreview(result);
}
