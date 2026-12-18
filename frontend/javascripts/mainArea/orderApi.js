
import { api, post } from "../auth/api.js";

/**
 * 訂單 API 共用模組。
 *
 * GET：
 * 查詢買家、賣家及指定訂單。
 *
 * POST：
 * 建立訂單、取消訂單、確認付款、
 * 出貨及完成訂單。
 */

const ORDERS_PATH = "/api/orders";

// ==========================================
// 1. 共用資料驗證
// ==========================================

function validateOrderId(orderId) {
    if (
        typeof orderId !== "string" ||
        !orderId.trim()
    ) {
        throw new Error("訂單 ID 不正確");
    }

    return orderId.trim();
}

/**
 * 驗證同一次結帳使用的 UUID。
 *
 * UUID 應由結帳流程建立並保存，
 * 不能在 createOrder() 內每次重新產生。
 */
function validateRequestKey(requestKey) {
    if (
        typeof requestKey !== "string" ||
        !requestKey.trim()
    ) {
        throw new Error("缺少結帳請求識別碼");
    }

    const value = requestKey.trim();

    // 檢查標準 UUID 文字格式
    const uuidPattern =
        /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

    if (!uuidPattern.test(value)) {
        throw new Error(
            "結帳請求識別碼必須為 UUID"
        );
    }

    return value;
}

// ==========================================
// 2. 查詢訂單 API
// ==========================================

/**
 * 取得目前登入會員的購買訂單。
 */
export async function fetchPurchaseOrders() {
    return api(
        `${ORDERS_PATH}/purchases`,
        {
            cache: "no-store"
        }
    );
}

/**
 * 取得目前登入會員的銷售訂單。
 */
export async function fetchSalesOrders() {
    return api(
        `${ORDERS_PATH}/sales`,
        {
            cache: "no-store"
        }
    );
}

/**
 * 根據訂單 ID 查詢訂單詳情。
 *
 * 權限由後端檢查：
 * 只有買家或賣家可以查看。
 */
export async function fetchOrderDetail(orderId) {
    const validId = validateOrderId(orderId);

    return api(
        `${ORDERS_PATH}/${encodeURIComponent(validId)}`,
        {
            cache: "no-store"
        }
    );
}

/**
 * 查詢某次正式結帳的提交結果。
 *
 * 使用原本的 requestKey（UUID），
 * 不建立訂單，也不修改庫存。
 */
export async function fetchCheckoutSubmissionStatus(requestKey) {

    const validRequestKey = validateRequestKey(requestKey);

    return api(
        `${ORDERS_PATH}/submissions/${encodeURIComponent(validRequestKey)}`,
        {
            cache: "no-store"
        }
    );
}

/**
 * 請求後端註銷「尚未完成」的結帳 UUID。
 * 不可與既有的訂單取消 API 混淆。
 */
export async function abandonCheckoutSubmission(requestKey) {
    const validRequestKey = validateRequestKey(requestKey);
    return post(
        `${ORDERS_PATH}/submissions/${encodeURIComponent(validRequestKey)}/cancel`,
        {}
    );
}

// ==========================================
// 3. 建立正式訂單
// ==========================================

/**
 * 建立訂單。
 *
 * body：
 * 必須符合後端 CreateOrderRequest 格式。
 *
 * requestKey：
 * 同一次結帳的 UUID。
 *
 * 注意：
 * - 第一次結帳前產生 UUID。
 * - 同一次結帳重試，沿用原本 UUID。
 * - 新的一次結帳，才使用新 UUID。
 */
export async function createOrder(body, requestKey) {

    // 檢查訂單資料
    if (
        !body ||
        typeof body !== "object" ||
        Array.isArray(body)
    ) {
        throw new Error("訂單資料不正確");
    }

    const validRequestKey =
        validateRequestKey(requestKey);

    // 先向後端取得本次 Session 的 CSRF Token
    const csrf = await api("/api/auth/csrf", {
        cache: "no-store"
    });

    if (
        typeof csrf?.headerName !== "string" ||
        !csrf.headerName.trim() ||
        typeof csrf?.token !== "string" ||
        !csrf.token.trim()
    ) {
        throw new Error(
            "無法取得 CSRF 驗證資料"
        );
    }

    // 真正送出訂單
    return api(
        ORDERS_PATH,
        {
            method: "POST",
            cache: "no-store",

            headers: {
                "Content-Type": "application/json",

                // Spring Security CSRF Header
                [csrf.headerName]: csrf.token,

                // 後端訂單防重複識別碼
                "X-Request-Key": validRequestKey
            },

            body: JSON.stringify(body)
        }
    );
}

// ==========================================
// 4. 取消訂單
// ==========================================

/**
 * 取消訂單。
 *
 * requestBody 格式仍須與實際
 * OrderCancellationController 核對。
 */
export async function cancelOrder(
    orderId,
    requestBody
) {
    const validId = validateOrderId(orderId);

    return post(
        `${ORDERS_PATH}/${encodeURIComponent(validId)}/cancel`,
        requestBody
    );
}

/**
 * 回覆取消訂單申請。
 *
 * approve：同意取消
 * reject：拒絕取消
 *
 * 只有另一方可以回覆，權限由後端驗證。
 */
export async function respondOrderCancellation(
    orderId,
    decision
) {
    const validId = validateOrderId(orderId);

    if (
        decision !== "approve" &&
        decision !== "reject"
    ) {
        throw new Error("取消申請的回覆不正確");
    }

    return post(
        `${ORDERS_PATH}/${encodeURIComponent(validId)}/cancel/respond`,
        { decision }
    );
}


// ==========================================
// 5. 賣家確認付款
// ==========================================

export async function confirmOrderPayment(orderId) {
    const validId = validateOrderId(orderId);

    return post(
        `${ORDERS_PATH}/${encodeURIComponent(validId)}/confirm-payment`
    );
}

// ==========================================
// 6. 賣家確認出貨
// ==========================================

export async function shipOrder(
    orderId,
    requestBody
) {
    const validId = validateOrderId(orderId);

    return post(
        `${ORDERS_PATH}/${encodeURIComponent(validId)}/ship`,
        requestBody
    );
}

// ==========================================
// 7. 買家確認完成訂單
// ==========================================

export async function completeOrder(orderId) {
    const validId = validateOrderId(orderId);

    return post(
        `${ORDERS_PATH}/${encodeURIComponent(validId)}/complete`
    );
}

export function notifyArrival(orderId) {
    const id = validateOrderId(orderId);
    return post(`${ORDERS_PATH}/${encodeURIComponent(id)}/notify-arrival`, { receiptVerified: true });
}
