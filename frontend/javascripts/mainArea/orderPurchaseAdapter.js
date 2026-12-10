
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

    return {
        id: order.id,

        // 標記資料來源，避免執行模擬操作
        source: "backend",

        status: order.status ?? "processing",

        createdAt: formatDate(order.createdAt),

        sellerName:
            order.sellerName ||
            "賣家資訊未提供",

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

        // 後端 requestedBy 是會員 ID，
        // 不是前端示範資料的 buyer/seller 字串。
        // 尚未取得角色對照前，不猜測申請方。
        requestedBy: null,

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
