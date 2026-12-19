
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
 * 支援新訂單及買賣雙方的狀態通知。
 */
export function getNotificationOrderId(notification) {

    if (
        !notification ||
        typeof notification !== "object" ||
        ![ORDER_NOTIFICATION_TYPE, "PURCHASE_UPDATED", "SALE_UPDATED", "AUCTION_WON"].includes(notification.type)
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
        notification.type === ORDER_NOTIFICATION_TYPE &&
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

    return Boolean(chatUrl(notification)) || Boolean(auctionProductUrl(notification)) || Boolean(winnerUrl(notification)) || notification?.targetType === "REVIEW" || Boolean(reportUrl(notification)) || getNotificationOrderId(notification) !== null;
}

/**
 * 產生訂單頁面網址。
 *
 * ORDER_PLACED 的接收者是賣家，
 * 所以進入「我的銷售訂單」。
 */
export function getNotificationOrderUrl(notification) {

    if (chatUrl(notification)) return chatUrl(notification);
    if (auctionProductUrl(notification)) return auctionProductUrl(notification);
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
        ["PURCHASE_UPDATED", "AUCTION_WON"].includes(notification.type) ? "purchase" : "sales"
    );

    url.searchParams.set(
        "orderId",
        orderId
    );

    return url.href;
}

// 聊天通知只接受會員 ID，直接開啟原本的一對一對話。
function chatUrl(notification) {
    const id = notification?.targetId;
    if (notification?.type !== "CHAT_MESSAGE" || notification.targetType !== "CHAT"
        || typeof id !== "string" || !/^[1-9]\d*$/.test(id) || !Number.isSafeInteger(Number(id))) return null;
    return "./messages.html?peerId=" + encodeURIComponent(id);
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

function auctionProductUrl(notification) {
    const id = notification?.targetId;
    if (notification?.targetType !== "PRODUCT" || typeof id !== "string" || !id.trim()) return null;
    return ["BID_PLACED", "BID_UPDATED", "PRICE_DROP", "AUCTION_LOST", "AUCTION_ENDED"].includes(notification.type)
        ? "./cardInfo.html?id=" + encodeURIComponent(id.trim()) : null;
}

function winnerUrl(notification) {
    return notification?.type === "AUCTION_WON" && notification.targetType === "PRODUCT" && notification.targetId
        ? "./checkout.html?auction=" + encodeURIComponent(notification.targetId)
        : null;
}

// 編號只在鈴鐺選單縮短，導覽仍讀取原始通知。
export function orderNoticeText(notification, compact = false) {
    const id = getNotificationOrderId(notification);
    const content = notification.content || '';
    const title = notification.title || '通知';
    if (winnerUrl(notification)) {
        const message = content.replace(/，請直接前往結帳填寫配送資料。$/u, "。");
        return { title, content: message + "請於得標後 72 小時內下單，逾時將送交管理員確認，仍可補下單。" };
    }
    if (notification.type === "BID_PLACED") {
        return { title, content: content.replace(/^你的商品「(.*)」有新的出價，請直接前往結帳填寫配送資料。$/su, "「$1」有新出價。") };
    }
    if (!id || notification.type === "AUCTION_WON") return { title, content };

    const actor = notification.type === 'PURCHASE_UPDATED' ? '賣家' : '買家';
    const number = compact ? '#' + id.slice(-8).toUpperCase() : id;
    // 舊版通知將商品寫在句子中，有些只保存商品名稱。
    const legacy = content.match(/^(?:你的商品)?「([\s\S]+)」(?:已有人下單|對方.*|賣家.*|買家.*)，請查看訂單詳情。$/u);
    const summary = legacy ? '商品：' + legacy[1] : content;
    return {
        title: title.replace(/^對方/u, actor),
        content: ['訂單編號：' + number, summary.replace(/ ×(\d+)(?=，另有|$)/u, ' × $1')]
            .filter(Boolean).join('\n')
    };
}
