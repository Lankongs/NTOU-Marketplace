
/**
 * 通知與訂單頁面的跳轉功能。
 *
 * 支援兩種後端通知格式：
 *
 * 1. 正式 ORDER 連結：
 *    targetType = "ORDER"
 *    targetId = 訂單 ID
 *
 * 2. 目前後端的 ORDER_PLACED 通知：
 *    id = "order-placed:訂單ID"
 *    targetType = "PRODUCT"
 *    targetId = 商品 ID
 *
 * 第二種情況不能把商品 ID 當成訂單 ID。
 */

const ORDER_NOTIFICATION_TYPE = "ORDER_PLACED";
const ORDER_ID_PREFIX = "order-placed:";

/**
 * 取得通知對應的訂單 ID。
 *
 * 僅處理「收到新訂單」通知，
 * 這類通知的收件者為賣家。
 */
export function getNotificationOrderId(notification) {

    if (
        !notification ||
        typeof notification !== "object" ||
        notification.type !== ORDER_NOTIFICATION_TYPE
    ) {
        return null;
    }

    // 情況一：
    // 未來後端若直接提供 ORDER 目標，
    // 就使用 targetId。
    if (
        notification.targetType === "ORDER" &&
        typeof notification.targetId === "string" &&
        notification.targetId.trim()
    ) {
        return notification.targetId.trim();
    }

    // 情況二：
    // 目前後端的新訂單通知，
    // 訂單 ID 存在通知 ID 的固定前綴後面。
    //
    // 僅接受後端目前使用的 PRODUCT 格式。
    if (
        notification.targetType === "PRODUCT" &&
        typeof notification.id === "string" &&
        notification.id.startsWith(ORDER_ID_PREFIX)
    ) {

        const orderId = notification.id
            .slice(ORDER_ID_PREFIX.length)
            .trim();

        return orderId || null;
    }

    // 其他通知不提供查看訂單功能
    return null;
}

/**
 * 判斷通知能否開啟訂單。
 */
export function canOpenNotificationOrder(notification) {

    return Boolean(winnerUrl(notification)) || notification?.targetType === "REVIEW" || Boolean(reportUrl(notification)) || getNotificationOrderId(notification) !== null;
}

/**
 * 產生訂單頁面網址。
 *
 * ORDER_PLACED 的接收者是賣家，
 * 所以進入「我的銷售訂單」。
 */
export function getNotificationOrderUrl(notification) {

    if (winnerUrl(notification)) return winnerUrl(notification);
    const report = reportUrl(notification);
    if (report) return report;
    if (notification?.targetType === "REVIEW") {
        const tab = notification.targetId === "pending" ? "pending" : "received";
        return new URL("./selfPage.html?view=reviews&tab=" + tab, window.location.href).href;
    }
    const orderId = getNotificationOrderId(
        notification
    );

    if (!orderId) {
        return null;
    }

    const url = new URL(
        "./selfPage.html",
        window.location.href
    );

    url.searchParams.set(
        "view",
        "sales"
    );

    url.searchParams.set(
        "orderId",
        orderId
    );

    return url.href;
}

/**
 * 開啟通知對應的訂單。
 *
 * 只執行頁面跳轉，
 * 不會自動將通知標記為已讀。
 */
export function openNotificationOrder(notification) {

    const url = getNotificationOrderUrl(
        notification
    );

    if (!url) {
        return false;
    }

    window.location.assign(url);

    return true;
}

function reportUrl(notification) {
    if (notification?.targetType === "ADMIN_REPORT" && notification.targetId) {
        return "./admin.html?case=" + encodeURIComponent(notification.targetId);
    }
    return notification?.targetType === "REPORT" ? "./myReports.html" : null;
}

function winnerUrl(notification) {
    return notification?.type === "AUCTION_WON" && notification.targetType === "PRODUCT" && notification.targetId
        ? "./checkout.html?auction=" + encodeURIComponent(notification.targetId)
        : null;
}
