
import {
    getNotifications,
    markNotificationRead,
    markAllNotificationsRead
} from './notificationApi.js';

import {
    syncNotificationMenu,
    ORDER_NOTIFICATIONS_CHANGED,
    CHAT_NOTIFICATIONS_CHANGED,
    NOTIFICATION_READ
} from './notificationMenu.js';

import {
    orderNoticeText,
    canOpenNotificationOrder,
    openNotificationOrder
} from './notificationOrderLink.js';

/**
 * 完整通知中心。
 *
 * 保留：
 * - 通知列表
 * - 單筆標記已讀
 * - 全部標記已讀
 * - 未讀數量
 * - 錯誤與重試處理
 *
 * 新增：
 * - ORDER 通知的「查看訂單」按鈕
 */

// ==========================================
// 1. 初始化通知頁
// ==========================================

function initNotificationPage() {
    const list = document.getElementById(
        'notification-page-list'
    );

    if (!list || list.dataset.initialized) {
        return;
    }

    list.dataset.initialized = 'true';

    const readAll = document.getElementById(
        'notification-read-all'
    );

    const summary = document.getElementById(
        'notification-summary'
    );

    const status = document.getElementById(
        'notification-page-status'
    );

    const statusText = document.getElementById(
        'notification-status-text'
    );

    const retry = document.getElementById(
        'notification-retry'
    );

    const login = document.getElementById(
        'notification-login'
    );

    const notice = document.getElementById(
        'notification-notice'
    );

    let notifications = [];
    let available = false;
    let busy = false;
    let liveReloadQueued = false;
    let noticeTimer = null;
    let pageVisible = true;
    let lifecycle = 0;

    // 保存通知對應的畫面節點
    const notificationNodes = new Map();

    // ======================================
    // 2. 更新按鈕狀態
    // ======================================

    function updateButtons() {
        readAll.disabled =
            busy ||
            !available ||
            !notifications.some(
                item => item.readAt == null
            );

        retry.disabled = busy;

        list.querySelectorAll('button')
            .forEach(button => {
                button.disabled = busy || !available;
            });

        list.setAttribute(
            'aria-busy',
            String(busy)
        );
    }

    // ======================================
    // 3. 顯示狀態與錯誤
    // ======================================

    function showStatus(
        message,
        { canRetry = false, needsLogin = false } = {}
    ) {
        status.hidden = false;
        statusText.textContent = message;
        retry.hidden = !canRetry;
        login.hidden = !needsLogin;
    }

    function clearNoticeTimer() {
        if (noticeTimer !== null) {
            clearTimeout(noticeTimer);
        }

        noticeTimer = null;
    }

    function showNotice(
        message,
        isError = false,
        autoHide = false
    ) {
        clearNoticeTimer();

        if (!pageVisible) {
            return;
        }

        notice.textContent = message;
        notice.hidden = !message;

        notice.classList.toggle(
            'ntou-notifications-notice-error',
            isError
        );

        notice.classList.toggle(
            'ntou-notifications-notice-floating',
            Boolean(message && autoHide && !isError)
        );

        if (message && autoHide) {
            noticeTimer = setTimeout(() => {
                noticeTimer = null;
                notice.hidden = true;
                notice.textContent = '';
            }, 2500);
        }
    }

    // ======================================
    // 4. 更新通知數量
    // ======================================

    function updateSummary() {
        const unread = notifications.filter(
            item => item.readAt == null
        ).length;

        summary.textContent =
            `共 ${notifications.length} 筆通知，` +
            `${unread} 筆未讀`;
    }

    // ======================================
    // 5. 顯示通知列表
    // ======================================

    function render() {
        list.replaceChildren();
        notificationNodes.clear();

        updateSummary();

        status.hidden = notifications.length > 0;

        if (!notifications.length) {
            showStatus('目前沒有通知');
        }

        for (const notification of notifications) {
            const display = orderNoticeText(notification);
            const unread =
                notification.readAt == null;

            const item = element(
                'li',
                'ntou-notification-item ntou-notifications-row'
            );

            if (unread) {
                item.classList.add(
                    'ntou-notification-item-unread'
                );
            }

            const details = element(
                'div',
                'ntou-notifications-details'
            );

            const heading = element(
                'div',
                'ntou-notification-item-title'
            );

            const title = element(
                'h2',
                'ntou-notifications-item-title',
                display.title
            );

            const label = element(
                'span',
                unread
                    ? 'ntou-notification-unread-label'
                    : 'ntou-notifications-read-label',
                unread ? '未讀' : '已讀'
            );

            heading.append(title, label);

            const time = element(
                'time',
                'ntou-notification-time'
            );

            const date = new Date(
                notification.createdAt
            );

            if (
                notification.createdAt &&
                !Number.isNaN(date.getTime())
            ) {
                time.dateTime = date.toISOString();

                time.textContent = date.toLocaleString(
                    'zh-TW',
                    { hour12: false }
                );
            } else {
                time.textContent = '時間未提供';
            }

            details.append(
                heading,
                element(
                    'p',
                    'ntou-notification-content',
                    display.content
                ),
                time
            );

            item.append(details);

            // ==================================
            // 新增：查看訂單按鈕
            // ==================================

            if (canOpenNotificationOrder(notification)) {
                const openButton = element(
                    'button',
                    'btn btn-sm btn-outline-primary',
                    notification.type === 'CHAT_MESSAGE' ? '前往聊天室' :
                    notification.type === 'AUCTION_WON' && notification.targetType === 'PRODUCT' ? '前往結帳' :
                    ['BID_PLACED', 'BID_UPDATED', 'PRICE_DROP', 'AUCTION_LOST', 'AUCTION_ENDED'].includes(notification.type) ? '前往商品頁面' :
                    ['REPORT', 'ADMIN_REPORT'].includes(notification.targetType) ? '查看紀錄' :
                    notification.targetType === 'REVIEW' ? '查看評價' : '查看訂單'
                );

                openButton.type = 'button';

                openButton.addEventListener(
                    'click',
                    () => {
                        if (notification.readAt == null) {
                            changeReadState(notification.id, false, notification);
                        } else if (pageVisible && !busy && available) {
                            openNotificationOrder(notification);
                        }
                    }
                );

                item.append(openButton);
            }

            // ==================================
            // 保留：標記已讀按鈕
            // ==================================

            if (unread) {
                const readButton = element(
                    'button',
                    'btn btn-sm btn-outline-secondary ntou-notifications-read-button',
                    '標記已讀'
                );

                readButton.type = 'button';

                readButton.dataset.notificationRead =
                    notification.id;

                readButton.addEventListener(
                    'click',
                    () => {
                        changeReadState(notification.id);
                    }
                );

                item.append(readButton);
            }

            list.append(item);

            notificationNodes.set(notification.id, {
                item,
                label
            });
        }

        updateButtons();
    }

    // ======================================
    // 6. 從後端讀取通知
    // ======================================

    async function load(quiet) {
        const version = lifecycle;
        if (!quiet) available = false;

        if (!notifications.length) {
            summary.textContent =
                '查看你的最新通知與已讀狀態';
        }

        if (!quiet) showStatus('通知載入中…');
        updateButtons();

        try {
            const result = await getNotifications();
            if (!pageVisible || version !== lifecycle) return false;
            notifications = result;

            available = true;

            render();

            // 同步右上角鈴鐺的紅點
            syncNotificationMenu(notifications);

            return true;

        } catch (error) {
            if (!pageVisible || version !== lifecycle) return false;
            if (error.status === 401) {
                available = false;
                showNotice('');

                showStatus(
                    '尚未登入或登入已過期，請重新登入以查看通知',
                    { needsLogin: true }
                );

                syncNotificationMenu(null);

            } else if (!quiet) {
                showStatus(
                    '通知載入失敗，請稍後重試',
                    { canRetry: true }
                );

                syncNotificationMenu(undefined);
            }

            return false;
        }
    }

    function finishRequest() {
        busy = false;
        updateButtons();
        if (liveReloadQueued && pageVisible) {
            liveReloadQueued = false;
            reload(true);
        }
    }

    async function reload(quiet = false) {
        if (!pageVisible) return;
        const version = lifecycle;
        if (busy) {
            if (quiet) liveReloadQueued = true;
            return;
        }

        busy = true;
        if (!quiet) showNotice('');

        try {
            await load(quiet);
        } finally {
            if (version === lifecycle) finishRequest();
        }
    }

    // ======================================
    // 7. 更新通知已讀狀態
    // ======================================

    function updateReadState(id, all, syncMenu = true) {
        const readAt = new Date().toISOString();

        for (const notification of notifications) {
            if (
                notification.readAt != null ||
                (!all && notification.id !== id)
            ) {
                continue;
            }

            notification.readAt = readAt;

            const nodes = notificationNodes.get(
                notification.id
            );

            if (!nodes) {
                continue;
            }

            nodes.item.classList.remove(
                'ntou-notification-item-unread'
            );

            nodes.label.className =
                'ntou-notifications-read-label';

            nodes.label.textContent = '已讀';

            // 只移除標記已讀按鈕，
            // 不要誤刪新增的「查看訂單」按鈕
            nodes.item.querySelector(
                '[data-notification-read]'
            )?.remove();
        }

        updateSummary();

        if (syncMenu) syncNotificationMenu(notifications);
        updateButtons();
    }

    async function changeReadState(
        id,
        all = false,
        destination = null
    ) {
        if (!pageVisible || busy || !available) {
            return;
        }

        busy = true;
        const version = lifecycle;
        const canWrite = () => pageVisible && version === lifecycle;
        showNotice('');
        updateButtons();

        try {
            if (all) {
                await markAllNotificationsRead(canWrite);
            } else {
                await markNotificationRead(id, canWrite);
            }

            if (!canWrite()) return;
            updateReadState(id, all);

            status.hidden = true;

            // 等待後端確認已讀並同步畫面，才離開通知中心。
            if (destination) {
                openNotificationOrder(destination);
            }

            if (all) {
                showNotice(
                    '已將全部通知標記為已讀',
                    false,
                    true
                );
            }

        } catch (error) {
            if (!canWrite()) return;
            if (error.status === 401) {
                available = false;

                showStatus(
                    '登入已過期，請重新登入',
                    { needsLogin: true }
                );

                syncNotificationMenu(null);

            } else if (error.status === 404) {
                showNotice(
                    '這筆通知已不存在或無法存取，請重新載入確認',
                    true
                );

                showStatus(
                    '可重新載入以確認最新狀態',
                    { canRetry: true }
                );

            } else if (error.status === 403) {
                showNotice(
                    'CSRF 驗證仍未通過，請重新整理後再試',
                    true
                );

            } else {
                showNotice(
                    '已讀操作未完成，請稍後重試；若狀態不確定，可重新載入確認',
                    true
                );

                retry.hidden = false;
                status.hidden = false;
                statusText.textContent =
                    '可重新載入以確認最新狀態';
            }

        } finally {
            if (version === lifecycle) finishRequest();
        }
    }

    // ======================================
    // 8. 綁定頁面事件
    // ======================================

    readAll.addEventListener(
        'click',
        () => changeReadState(null, true)
    );

    retry.addEventListener(
        'click',
        () => reload()
    );

    window.addEventListener(ORDER_NOTIFICATIONS_CHANGED, () => {
        if (pageVisible) reload(true);
    });
    window.addEventListener(CHAT_NOTIFICATIONS_CHANGED, () => {
        if (pageVisible) reload(true);
    });
    window.addEventListener(NOTIFICATION_READ, event => {
        if (pageVisible && available) updateReadState(event.detail, false, false);
    });

    window.addEventListener(
        'pagehide',
        () => {
            showNotice('');
            pageVisible = false;
            // 離開前移除私人通知，返回時只接受新 Session 查詢結果。
            lifecycle++;
            busy = available = liveReloadQueued = false;
            notifications = [];
            notificationNodes.clear();
            list.replaceChildren();
            summary.textContent = '正在確認登入狀態…';
            showStatus('正在確認登入狀態…');
            updateButtons();
        }
    );

    window.addEventListener(
        'pageshow',
        event => {
            pageVisible = true;

            if (event.persisted) {
                reload();
            }
        }
    );

    reload();
}

// ==========================================
// 9. 安全建立 HTML 元素
// ==========================================

function element(tag, className, text) {
    const node = document.createElement(tag);

    node.className = className;

    if (text !== undefined) {
        node.textContent = text;
    }

    return node;
}

// ==========================================
// 10. 啟動通知中心
// ==========================================

if (document.readyState === 'loading') {
    document.addEventListener(
        'DOMContentLoaded',
        initNotificationPage,
        { once: true }
    );
} else {
    initNotificationPage();
}
