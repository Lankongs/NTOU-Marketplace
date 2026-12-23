
/**
 * 將後端 Order 轉成現有銷售訂單卡片需要的資料格式。
 *
 * 只負責轉換顯示資料，不建立或修改真正的訂單。
 */

const SHIPPING_LABELS = {
    meet: "校內面交",
    seven: "7-ELEVEN 取貨",
    family: "全家取貨",
    post: "郵寄包裹"
};

function formatDate(value) {
    if (!value) {
        return "時間未提供";
    }

    const date = new Date(value);

    if (Number.isNaN(date.getTime())) {
        return "時間未提供";
    }

    return date.toLocaleString("zh-TW", {
        hour12: false
    });
}

function formatShippingInfo(info) {
    if (!info || typeof info !== "object" ||
        Array.isArray(info)) {
        return "配送資訊未提供";
    }

    const values = Object.values(info)
        .filter(value =>
            typeof value === "string" &&
            value.trim().length > 0
        );

    return values.length > 0
        ? values.join(" / ")
        : "配送資訊未提供";
}

function normalizePaymentStatus(status) {
    // 前端舊版卡片以 unpaid 表示尚未付款。
    // 後端實際使用 pending。
    if (status === "pending") {
        return "unpaid";
    }

    return status || "unpaid";
}

function normalizeRequester(order) {
    if (order.requestedBy == null) {
        return "";
    }

    if (order.requestedBy === order.buyerId) {
        return "buyer";
    }

    if (order.requestedBy === order.sellerId) {
        return "seller";
    }

    return "";
}

/**
 * 轉換單筆後端銷售訂單。
 */
export function normalizeSalesOrder(order) {
    if (!order || typeof order !== "object" ||
        Array.isArray(order)) {
        throw new Error("銷售訂單資料格式不正確");
    }

    if (typeof order.id !== "string" ||
        !order.id.trim()) {
        throw new Error("銷售訂單缺少訂單 ID");
    }

    if (!Array.isArray(order.items) ||
        order.items.length === 0) {
        throw new Error("銷售訂單缺少商品明細");
    }

    const shippingCode =
        order.shippingCode || order.shippingMethod || "";

    const items = order.items.map(item => {
        if (!item || typeof item !== "object") {
            throw new Error("訂單商品格式不正確");
        }

        return {
            productId: item.productId,
            variant: item.variant || "default",
            name: item.name || "未命名商品",
            image: item.image || "",
            unitPrice: Number(item.unitPrice),
            quantity: Number(item.quantity)
        };
    });

    return {
        // 標記來源，避免與前端模擬交易混淆
        source: "backend",
        arrivalNotifiedAt: order.arrivalNotifiedAt ?? null,
        autoCompleteAt: order.autoCompleteAt ?? null,
        receiptPausedAt: order.receiptPausedAt ?? null,
        receiptBlocked: order.receiptBlocked === true,
        completedAutomatically: order.completedAutomatically === true,

        id: order.id,
        isAuction: Boolean(order.auctionAwardId) ||
    (Array.isArray(order.items) &&
        order.items.some(item => item.auction === true)),
        buyerId: order.buyerId,
        sellerId: order.sellerId,

        buyerName: order.buyerName || "買家",
        sellerName: order.sellerName || "賣家",

        status: order.status || "processing",
        createdAt: formatDate(order.createdAt),

        items,

        shippingCode,
        shippingMethod:
            SHIPPING_LABELS[shippingCode] ||
            shippingCode ||
            "配送方式未提供",

        shippingInfo: order.shippingInfo || {},
        destination: formatShippingInfo(order.shippingInfo),

        shippingFee: Number(order.shippingFee ?? 0),
        subtotal: Number(order.subtotal ?? 0),
        totalAmount: Number(order.totalAmount ?? 0),

        paymentMethod: order.paymentMethod,
        paymentStatus: normalizePaymentStatus(
            order.paymentStatus
        ),

        shipmentStatus: order.shipmentStatus || "pending",

        // 後端欄位叫 tracingNumber，
        // 舊前端使用 trackingNumber
        trackingNumber: order.tracingNumber || "",

        cancelStatus: order.cancelStatus || "none",
        requestedBy: normalizeRequester(order),
        cancelReason: order.cancelReason || "",
        cancelHistory: [],

        confirmedAt: order.confirmedAt || null,
        shippedAt: order.shippedAt || null,
        completedAt: order.completedAt || null,
        cancelledAt: order.cancelledAt || null,

        inventoryAdjusted:
            order.inventoryAdjusted === true,

        inventoryRestored:
            order.inventoryRestored === true
    };
}

/**
 * 轉換整份銷售訂單列表。
 */
export function normalizeSalesOrders(orders) {
    if (!Array.isArray(orders)) {
        throw new Error("後端銷售訂單列表格式不正確");
    }

    return orders.map(normalizeSalesOrder);
}
