
import {
    getNotifications,
    markNotificationRead
} from './notificationApi.js';

import {
    orderNoticeText,
    canOpenNotificationOrder,
    openNotificationOrder
} from './notificationOrderLink.js';

let currentMenu = null;

export const ORDER_NOTIFICATIONS_CHANGED = 'ntou-order-notifications-changed';
export const CHAT_NOTIFICATIONS_CHANGED = 'ntou-chat-notifications-changed';
export const NOTIFICATION_READ = 'ntou-notification-read';

const STYLE_ID = 'ntou-notification-styles';

/**
 * 通知中心更新列表後，
 * 同步右上角通知選單與未讀紅點。
 */
export function syncNotificationMenu(notifications) {
    currentMenu?.update(notifications);
}

/**
 * 初始化右上角通知鈴鐺。
 *
 * 保留：
 * 1. 最近五筆通知
 * 2. 未讀紅點
 * 3. 關閉選單
 * 4. 查看全部通知
 * 5. 通知載入失敗處理
 *
 * 新增：
 * ORDER 通知可以直接查看對應訂單。
 */
export function initNotificationMenu() {

    const button = document.getElementById(
        'notify-button'
    );

    // 同一顆按鈕不重複綁定事件
    if (currentMenu?.button === button) {
        return;
    }

    // 導覽列被重建時清理舊選單
    currentMenu?.destroy();
    currentMenu = null;

    if (!button) {
        return;
    }

    loadStyles();

    const events = new AbortController();

    const options = {
        signal: events.signal
    };

    // ======================================
    // 1. 建立通知未讀紅點
    // ======================================

    const badge = element(
        'span',
        'ntou-notification-dot'
    );

    badge.hidden = true;
    badge.setAttribute(
        'aria-hidden',
        'true'
    );

    button.classList.add(
        'ntou-notification-button'
    );

    button.append(badge);

    button.setAttribute(
        'aria-label',
        '通知'
    );

    button.setAttribute(
        'aria-expanded',
        'false'
    );

    button.setAttribute(
        'aria-controls',
        'ntou-notification-menu'
    );

    button.title = '通知';

    // ======================================
    // 2. 建立通知小選單
    // ======================================

    const panel = element(
        'section',
        'ntou-notification-menu'
    );

    panel.id = 'ntou-notification-menu';
    panel.hidden = true;

    panel.setAttribute(
        'aria-label',
        '最近通知'
    );

    const heading = element(
        'div',
        'ntou-notification-menu-heading'
    );

    heading.append(
        element(
            'h2',
            'ntou-notification-menu-title',
            '通知'
        )
    );

    const closeButton = element(
        'button',
        'ntou-notification-close btn btn-sm btn-outline-secondary',
        '關閉'
    );

    closeButton.type = 'button';
    heading.append(closeButton);

    const body = element(
        'div',
        'ntou-notification-menu-body'
    );

    body.setAttribute(
        'aria-live',
        'polite'
    );

    const readError = element('p', 'text-danger small px-3 mb-2');
    readError.hidden = true;
    readError.setAttribute('role', 'alert');

    // 保留原本的完整通知中心入口
    const footer = element(
        'a',
        'ntou-notification-menu-footer',
        '查看全部通知'
    );

    footer.href = './notifications.html';

    panel.append(
        heading,
        body,
        readError,
        footer
    );

    // 放在 body，避免手機版導覽列裁切
    document.body.append(panel);

    let pending = null;
    let disposed = false;
    let revision = 0;
    let lifecycle = 0;
    let notifications = [];
    let opening = null;

    // ======================================
    // 3. 關閉通知小選單
    // ======================================

    function close(restoreFocus = false) {

        panel.hidden = true;

        button.setAttribute(
            'aria-expanded',
            'false'
        );

        if (restoreFocus) {
            button.focus();
        }
    }

    // ======================================
    // 4. 計算通知選單位置
    // ======================================

    function position() {

        if (panel.hidden) {
            return;
        }

        const rect =
            button.getBoundingClientRect();

        const width = Math.min(
            380,
            Math.max(0, window.innerWidth - 24)
        );

        panel.style.width = `${width}px`;

        panel.style.left = `${
            Math.max(
                12,
                Math.min(
                    rect.right - width,
                    window.innerWidth - width - 12
                )
            )
        }px`;

        const top = Math.max(
            12,
            Math.min(
                rect.bottom + 8,
                window.innerHeight - 180
            )
        );

        panel.style.top = `${top}px`;

        panel.style.maxHeight = `${
            Math.max(
                0,
                window.innerHeight - top - 12
            )
        }px`;
    }

    // ======================================
    // 5. 顯示載入狀態或錯誤
    // ======================================

    function showMessage(
        message,
        actionText,
        action
    ) {

        const state = element(
            'div',
            'ntou-notification-state'
        );

        state.append(
            element(
                'p',
                '',
                message
            )
        );

        if (actionText) {

            const control = element(
                'button',
                'btn btn-sm btn-outline-primary',
                actionText
            );

            control.type = 'button';

            control.addEventListener(
                'click',
                action,
                options
            );

            state.append(control);
        }

        body.replaceChildren(state);
    }

    // ======================================
    // 6. 顯示最近通知
    // ======================================

    function render(result) {
        notifications = result;

        // 使用完整通知列表判斷未讀，
        // 不能只檢查最近五筆。
        const unread = notifications.some(
            notification =>
                notification.readAt == null
        );

        badge.hidden = !unread;

        button.setAttribute(
            'aria-label',
            unread
                ? '通知，有未讀通知'
                : '通知，沒有未讀通知'
        );

        if (!notifications.length) {
            showMessage('目前沒有通知');
            return;
        }

        const list = element(
            'ul',
            'ntou-notification-list'
        );

        // 只顯示最近五筆，
        // 保留後端傳回的排序。
        for (
            const notification of
            notifications.slice(0, 5)
        ) {
            const display = orderNoticeText(notification, true);

            const item = element(
                'li',
                'ntou-notification-item'
            );

            if (
                notification.readAt == null
            ) {
                item.classList.add(
                    'ntou-notification-item-unread'
                );
            }

            const details = element(
                'div',
                'ntou-notification-menu-item-content'
            );

            const title = element(
                'div',
                'ntou-notification-item-title'
            );

            title.append(
                element(
                    'span',
                    '',
                    display.title
                )
            );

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

                time.dateTime =
                    date.toISOString();

                time.textContent =
                    date.toLocaleString(
                        'zh-TW',
                        { hour12: false }
                    );

            } else {
                time.textContent =
                    '時間未提供';
            }

            details.append(
                title,

                element(
                    'p',
                    'ntou-notification-content',
                    display.content
                ),

                time
            );

            item.append(details);

            // ==============================
            // 新增：查看訂單按鈕
            // ==============================

            if (
                canOpenNotificationOrder(
                    notification
                )
            ) {

                const openButton = element(
                    'button',
                    'btn btn-sm btn-outline-primary mt-2',
                    notification.type === 'CHAT_MESSAGE' ? '前往聊天室' :
                    notification.type === 'AUCTION_WON' && notification.targetType === 'PRODUCT' ? '前往結帳' :
                    ['BID_PLACED', 'BID_UPDATED', 'PRICE_DROP', 'AUCTION_LOST', 'AUCTION_ENDED'].includes(notification.type) ? '前往商品頁面' :
                    ['REPORT', 'ADMIN_REPORT'].includes(notification.targetType) ? '查看紀錄' :
                    notification.targetType === 'REVIEW' ? '查看評價' : '查看訂單'
                );

                openButton.type = 'button';
                openButton.disabled = opening !== null;

                openButton.setAttribute(
                    'aria-label',
                    `查看通知「${
                        display.title
                    }」對應的紀錄`
                );

                openButton.addEventListener(
                    'click',
                    () => openNotice(notification),
                    options
                );

                details.append(openButton);
            }

            // ==============================
            // 保留：未讀通知的小紅點
            // ==============================

            if (
                notification.readAt == null
            ) {

                const dot = element(
                    'span',
                    'ntou-notification-item-dot'
                );

                dot.setAttribute(
                    'role',
                    'img'
                );

                dot.setAttribute(
                    'aria-label',
                    '未讀通知'
                );

                item.append(dot);
            }

            list.append(item);
        }

        body.replaceChildren(list);
    }

    async function openNotice(notification) {
        if (opening || disposed || !pageActive) return;
        if (notification.readAt != null) {
            openNotificationOrder(notification);
            return;
        }

        const operation = {};
        opening = operation;
        const canWrite = () => opening === operation && !disposed && pageActive;
        body.querySelectorAll('button').forEach(button => { button.disabled = true; });
        readError.hidden = true;
        // 已送出的 GET 可能仍帶著舊的未讀狀態，避免覆蓋 PATCH 結果。
        revision++;

        try {
            await markNotificationRead(notification.id, canWrite);
            if (!canWrite()) return;
            const readAt = new Date().toISOString();
            render(notifications.map(item => item.id === notification.id && item.readAt == null
                ? { ...item, readAt } : item));
            window.dispatchEvent(new CustomEvent(NOTIFICATION_READ, { detail: notification.id }));
            openNotificationOrder(notification);
        } catch (error) {
            if (!canWrite()) return;
            if (error.status === 401) {
                currentMenu.update(null);
            } else {
                readError.textContent = error.status === 404
                    ? '這筆通知已不存在或無法存取，請重新開啟通知選單'
                    : error.status === 403
                        ? 'CSRF 驗證仍未通過，請重新整理後再試'
                        : '已讀操作未完成，請稍後重試';
                readError.hidden = false;
            }
        } finally {
            if (opening === operation) {
                opening = null;
                // 成功後若仍停留在此頁，也要恢復按鈕及接續即時刷新。
                if (pageActive && !disposed) {
                    body.querySelectorAll('button').forEach(button => { button.disabled = false; });
                    if (liveRefreshQueued && !pending) {
                        liveRefreshQueued = false;
                        refresh(true);
                    }
                }
            }
        }
    }

    // ======================================
    // 7. 向後端取得通知
    // ======================================

    let orderStream = null;
    let pageActive = true;
    let liveRefreshQueued = false;

    function connectOrderStream() {
        if (orderStream || disposed || !pageActive || typeof EventSource !== 'function') {
            return;
        }

        orderStream = new EventSource('/api/notifications/order-stream');
        const stream = orderStream;
        for (const eventName of ['ready', 'order-placed', 'order-changed', 'auction-changed', 'chat-message']) {
            orderStream.addEventListener(eventName, () => {
                if (disposed || !pageActive || stream !== orderStream) return;

                // 聊天事件只刷新通知，避免訂單頁也重新查詢。
                window.dispatchEvent(new Event(eventName === 'chat-message'
                    ? CHAT_NOTIFICATIONS_CHANGED : ORDER_NOTIFICATIONS_CHANGED));
                if (!document.getElementById('notification-page-list')) {
                    refresh(true);
                }
            });
        }
    }

    function closeOrderStream() {
        orderStream?.close();
        orderStream = null;
    }

    async function refresh(quiet = false) {
        if (!pageActive) return;
        if (opening) {
            liveRefreshQueued = true;
            return;
        }

        // 前一次請求尚未完成時，
        // 不重複送出請求。
        if (pending) {
            if (quiet) liveRefreshQueued = true;
            return pending;
        }

        if (!quiet) {
            readError.hidden = true;
            badge.hidden = true;
            button.setAttribute('aria-label', '通知');
            showMessage('通知載入中…');
            body.setAttribute('aria-busy', 'true');
        }

        const requestRevision = revision;
        const requestLifecycle = lifecycle;

        pending = (async () => {

            try {

                const notifications =
                    await getNotifications();

                if (
                    !disposed &&
                    pageActive &&
                    button.isConnected &&
                    requestRevision === revision
                ) {
                    render(notifications);
                    connectOrderStream();
                }

            } catch (error) {

                if (
                    disposed ||
                    !button.isConnected ||
                    requestRevision !== revision
                ) {
                    return;
                }

                if (error.status === 401) {
                    closeOrderStream();
                    notifications = [];
                    readError.hidden = true;
                    badge.hidden = true;
                    button.setAttribute('aria-label', '通知');

                    showMessage(
                        '請先登入以查看通知',
                        '前往登入',
                        () => {
                            window.location.assign(
                                './login.html'
                            );
                        }
                    );

                } else if (!quiet) {

                    showMessage(
                        '通知載入失敗，請稍後再試',
                        '重新載入',
                        () => refresh()
                    );
                }

            } finally {
                // 跨頁返回後，舊查詢不可解除新查詢的鎖定。
                if (requestLifecycle !== lifecycle) return;
                body.removeAttribute(
                    'aria-busy'
                );

                pending = null;
                if (liveRefreshQueued && !disposed) {
                    liveRefreshQueued = false;
                    refresh(true);
                }
            }

        })();

        return pending;
    }

    // ======================================
    // 8. 綁定通知鈴鐺事件
    // ======================================

    button.addEventListener(
        'click',
        () => {

            if (!panel.hidden) {
                close();
                return;
            }

            panel.hidden = false;

            button.setAttribute(
                'aria-expanded',
                'true'
            );

            position();
            refresh();

        },
        options
    );

    closeButton.addEventListener(
        'click',
        () => close(true),
        options
    );

    // 點擊選單外部就關閉
    document.addEventListener(
        'click',
        event => {

            if (
                !panel.contains(event.target) &&
                !button.contains(event.target)
            ) {
                close();
            }

        },
        options
    );

    // 按 Escape 關閉通知選單
    document.addEventListener(
        'keydown',
        event => {

            if (
                event.key === 'Escape' &&
                !panel.hidden
            ) {

                event.preventDefault();
                close(true);
            }

        },
        options
    );

    window.addEventListener(
        'resize',
        position,
        options
    );

    window.addEventListener(
        'scroll',
        position,
        {
            ...options,
            capture: true
        }
    );

    window.addEventListener('pagehide', () => {
        pageActive = false;
        revision++;
        lifecycle++;
        opening = null;
        notifications = [];
        readError.hidden = true;
        pending = null;
        liveRefreshQueued = false;
        closeOrderStream();
        close();
        badge.hidden = true;
        button.setAttribute('aria-label', '通知');
        showMessage('正在確認登入狀態…');
    }, options);

    window.addEventListener(
        'pageshow',
        event => {
            pageActive = true;

            if (event.persisted) {
                close();
                // GET 通知本身驗證目前 Session 成功後才重新建立 SSE。
                refresh();
            }

        },
        options
    );

    // ======================================
    // 9. 提供通知中心同步狀態
    // ======================================

    currentMenu = {

        button,

        update(notifications) {
            if (!pageActive) return;

            // 忽略較早的 API 結果
            revision++;

            body.removeAttribute(
                'aria-busy'
            );

            if (
                Array.isArray(notifications)
            ) {

                render(notifications);
                connectOrderStream();

            } else {

                opening = null;
                notifications = [];
                readError.hidden = true;
                badge.hidden = true;

                button.setAttribute(
                    'aria-label',
                    '通知'
                );

                if (notifications === null) {
                    closeOrderStream();

                    showMessage(
                        '請先登入以查看通知',
                        '前往登入',
                        () => {
                            window.location.assign(
                                './login.html'
                            );
                        }
                    );

                } else {

                    showMessage(
                        '通知載入失敗，請稍後再試',
                        '重新載入',
                        () => refresh()
                    );
                }
            }
        },

        destroy() {

            disposed = true;

            // 清除所有已綁定的事件
            events.abort();
            closeOrderStream();

            panel.remove();
            badge.remove();
        }
    };

    // 進入網頁時就更新未讀紅點
    refresh();
}

// ==========================================
// 10. 載入通知選單 CSS
// ==========================================

function loadStyles() {

    const href = new URL(
        '../../notifications.css',
        import.meta.url
    ).href;

    const alreadyLoaded = [
        ...document.querySelectorAll(
            'link[rel="stylesheet"]'
        )
    ].some(
        link => link.href === href
    );

    if (
        document.getElementById(STYLE_ID) ||
        alreadyLoaded
    ) {
        return;
    }

    const link = document.createElement(
        'link'
    );

    link.id = STYLE_ID;
    link.rel = 'stylesheet';
    link.href = href;

    document.head.append(link);
}

// ==========================================
// 11. 安全建立 HTML 元素
// ==========================================

function element(
    tag,
    className,
    text
) {

    const node = document.createElement(
        tag
    );

    node.className = className;

    // 避免後端通知內容被當成 HTML 執行
    if (text !== undefined) {
        node.textContent = text;
    }

    return node;
}
