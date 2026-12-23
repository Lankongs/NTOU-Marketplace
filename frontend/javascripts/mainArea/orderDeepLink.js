
/**
 * 訂單深層連結功能。
 *
 * 例如：
 * selfPage.html?view=sales&orderId=abc123
 *
 * 功能：
 * 1. 找到指定訂單
 * 2. 自動切換訂單狀態頁籤
 * 3. 自動展開訂單詳情
 * 4. 捲動到指定訂單
 *
 * 支援示範訂單與後端非同步載入的真實訂單。
 */

// 取得網址參數
const params = new URLSearchParams(window.location.search);

const view = params.get("view");
const orderId = params.get("orderId")?.trim();

// 避免已經定位成功後，重複點擊訂單
let openedFromUrl = false;

// 避免多次快速觸發捲動
let scrollScheduled = false;

/**
 * 根據目前所在的訂單頁面，
 * 取得對應的列表和按鈕設定。
 */
function getOrderConfig() {

    if (view === "sales") {
        return {
            sectionId: "self-sales-section",
            listId: "sales-order-list",
            toggleAttribute: "data-sales-toggle",
            tabsSelector:
                "#sales-order-tabs [data-sales-status]",
            statusAttribute: "data-sales-status"
        };
    }

    if (view === "purchase") {
        return {
            sectionId: "self-purchase-section",
            listId: "purchase-order-list",
            toggleAttribute: "data-toggle-order",
            tabsSelector:
                "#purchase-order-tabs [data-order-status]",
            statusAttribute: "data-order-status"
        };
    }

    return null;
}

/**
 * 從訂單列表中找到指定訂單的展開按鈕。
 *
 * 不直接將訂單 ID 組合成 CSS Selector，
 * 避免 ID 含特殊字元時發生錯誤。
 */
function findOrderButton(list, attribute) {

    const buttons = list.querySelectorAll(
        `[${attribute}]`
    );

    return [...buttons].find(button =>
        button.getAttribute(attribute) === orderId
    );
}

/**
 * 嘗試切換不同訂單狀態頁籤。
 *
 * 例如新訂單通常在 processing，
 * 但完成或取消的訂單可能在其他分類。
 */
function findOrderAcrossTabs(config, list) {

    // 先檢查目前顯示的分類
    let button = findOrderButton(
        list,
        config.toggleAttribute
    );

    if (button) {
        return button;
    }

    const tabs = [
        ...document.querySelectorAll(
            config.tabsSelector
        )
    ];

    // 記住原本選取的頁籤
    const originalTab = tabs.find(tab =>
        tab.classList.contains("active")
    );

    // 依序嘗試其他分類
    for (const tab of tabs) {

        if (tab === originalTab) {
            continue;
        }

        // 使用原本 salesOrders.js / purchaseOrders.js
        // 已經綁定的頁籤事件
        tab.click();

        button = findOrderButton(
            list,
            config.toggleAttribute
        );

        if (button) {
            return button;
        }
    }

    // 沒找到指定訂單時，恢復原本的分類
    originalTab?.click();

    return null;
}

/**
 * 將指定訂單捲動到畫面中間，
 * 並加上醒目的邊框。
 */
function highlightAndScroll(card) {

    card.classList.add(
        "border-primary",
        "border-2"
    );

    if (scrollScheduled) {
        return;
    }

    scrollScheduled = true;

    requestAnimationFrame(() => {

        card.scrollIntoView({
            behavior: "smooth",
            block: "center"
        });

        scrollScheduled = false;
    });
}

/**
 * 嘗試定位網址指定的訂單。
 *
 * 如果訂單還沒載入，就先不處理。
 * 等後端載入完成後再重新執行。
 */
function openOrderFromUrl() {

    if (openedFromUrl) {
        return;
    }

    if (!orderId) {
        return;
    }

    const config = getOrderConfig();

    if (!config) {
        return;
    }

    const section = document.getElementById(
        config.sectionId
    );

    const list = document.getElementById(
        config.listId
    );

    if (!section || !list) {
        return;
    }

    // selfPage.js 會根據 view 自動切換區域。
    // 如果目前區域仍被隱藏，就先不定位。
    if (section.hidden) {
        return;
    }

    // 尋找訂單，必要時切換狀態分類
    let button = findOrderAcrossTabs(
        config,
        list
    );

    if (!button) {
        // API 可能尚未完成，等 ready 事件再找
        return;
    }

    // 尚未展開時，利用原本事件展開
    if (
        button.getAttribute("aria-expanded") !== "true"
    ) {
        button.click();
    }

    // 原本的 render() 會重建整個訂單列表，
    // 所以需要重新取得新的按鈕節點
    button = findOrderButton(
        list,
        config.toggleAttribute
    );

    const card = button?.closest(
        ".purchase-order-card"
    );

    if (!card) {
        return;
    }

    // 已找到並完成展開，避免再次執行
    openedFromUrl = true;

    highlightAndScroll(card);
}

/**
 * 原本的示範訂單：
 * 頁面載入完成後嘗試定位。
 */
window.addEventListener(
    "load",
    openOrderFromUrl
);

/**
 * 真實銷售訂單：
 * 等 salesOrders.js 從後端取得資料並 render 後，
 * 才開始定位。
 */
window.addEventListener(
    "ntou-sales-orders-ready",
    openOrderFromUrl
);

/**
 * 真實購買訂單：
 * 等 purchaseOrders.js 取得資料並 render 後，
 * 才尋找網址指定的訂單。
 */
window.addEventListener(
    "ntou-purchase-orders-ready",
    openOrderFromUrl
);