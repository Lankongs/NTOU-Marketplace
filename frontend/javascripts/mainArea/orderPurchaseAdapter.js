
/**
 * 將後端 Order 轉成買家訂單頁需要的格式。
 *
 * 僅轉換資料，不呼叫 API，
 * 不建立或修改任何訂單。
 */

const SHIPPING_NAMES = {
    meet: "校內面交",
    seven: "7-ELEVEN 取貨",
    family: "全家取貨",
    post: "郵寄包裹"
};

function formatDate(value) {
    if (!value) return "時間未提供";

    const date = new Date(value);

    if (Number.isNaN(date.getTime())) {
        return String(value);
    }

    return date.toLocaleString("zh-TW", {
        hour12: false
    });
}

function formatDestination(code, info) {
    if (!info || typeof info !== "object") {
        return "配送資料未提供";
    }

    if (code === "meet") {
        return [
            info.meetingPlace,
            info.meetingTime?.replace("T", " ")
        ].filter(Boolean).join("；") || "面交資料未提供";
    }

    if (code === "seven" || code === "family") {
        return [
            info.storeName,
            info.storeCode
                ? `店號 ${info.storeCode}`
                : "",
            info.storeAddress,
            info.recipientName
        ].filter(Boolean).join("，") || "門市資料未提供";
    }

    if (code === "post") {
        return [
            info.postalCode,
            info.address,
            info.recipientName
        ].filter(Boolean).join(" ") || "郵寄資料未提供";
    }

    return "配送資料未提供";
}

function normalizeItem(item) {
    return {
        productId: String(item.productId ?? ""),
        name: String(item.name ?? "未命名商品"),
        unitPrice: Number(item.unitPrice ?? 0),
        quantity: Number(item.quantity ?? 0),
        image: String(item.image ?? "")
    };
}


/**
 * 判斷取消申請是由買家還是賣家提出。
 *
 * 後端 requestedBy 儲存會員 ID，
 * 前端轉換成 buyer 或 seller。
 */
function getCancellationRequester(order) {

    if (order.requestedBy == null) {
        return null;
    }

    const requesterId = String(order.requestedBy);

    if (
        order.buyerId != null &&
        requesterId === String(order.buyerId)
    ) {
        return "buyer";
    }

    if (
        order.sellerId != null &&
        requesterId === String(order.sellerId)
    ) {
        return "seller";
    }

    return null;
}


function normalizeOrder(order) {
    if (!order || typeof order !== "object") {
        throw new Error("訂單資料格式不正確");
    }

    if (
        typeof order.id !== "string" ||
        !order.id.trim()
    ) {
        throw new Error("訂單缺少 ID");
    }

    if (
        !Array.isArray(order.items) ||
        order.items.length === 0
    ) {
        throw new Error("訂單缺少商品資料");
    }

    const shippingCode =
        String(order.shippingCode ?? "");

        // 保留後端提供的賣家 ID
        const sellerId =
            order.sellerId == null
                ? ""
                : String(order.sellerId);
        
        // 舊訂單沒有賣家名稱時，以 ID 作為備援
        
        const sellerName =
            String(order.sellerDisplayName ?? "").trim() ||
            String(order.sellerName ?? "").trim() ||
            (sellerId
                ? `賣家 #${sellerId}`
                : "賣家資訊未提供");

    return {
        id: order.id,
        isAuction: Boolean(order.auctionAwardId) ||
    (Array.isArray(order.items) &&
        order.items.some(item => item.auction === true)),

        // 標記資料來源，避免執行模擬操作
        source: "backend",
        shippingCode,
        arrivalNotifiedAt: order.arrivalNotifiedAt ?? null,
        autoCompleteAt: order.autoCompleteAt ?? null,
        receiptPausedAt: order.receiptPausedAt ?? null,
        receiptBlocked: order.receiptBlocked === true,
        completedAutomatically: order.completedAutomatically === true,

        status: order.status ?? "processing",

        createdAt: formatDate(order.createdAt),

        sellerId: sellerId,
        sellerName: sellerName,

        paymentStatus:
            order.paymentStatus ?? "pending",

        shipmentStatus:
            order.shipmentStatus ?? "pending",

        shippingMethod:
            SHIPPING_NAMES[shippingCode] ||
            order.shippingMethod ||
            shippingCode ||
            "未提供",

        destination: formatDestination(
            shippingCode,
            order.shippingInfo
        ),

        trackingNumber:
            order.tracingNumber ||
            "",

        shippingFee:
            Number(order.shippingFee ?? 0),

        subtotal:
            Number(order.subtotal ?? 0),

        totalAmount:
            Number(order.totalAmount ?? 0),

        cancelStatus:
            order.cancelStatus ?? "",

        cancelReason:
            order.cancelReason ?? "",

        
        // 將後端會員 ID 轉成買家或賣家角色
        requestedBy: getCancellationRequester(order),


        items: order.items.map(normalizeItem)
    };
}

/**
 * 轉換整份購買訂單列表。
 */
export function normalizePurchaseOrders(orders) {
    if (!Array.isArray(orders)) {
        throw new Error(
            "後端購買訂單回應必須是陣列"
        );
    }

    return orders.map(normalizeOrder);
}
