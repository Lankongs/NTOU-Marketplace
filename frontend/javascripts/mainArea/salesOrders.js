import { receiptNotice, canNotifyArrival } from './receipt.js';

import {
    getPreviewOrders,
    applyPreviewAction,
    hasRequestedCancellation,
    initializeSharedSalesDemos,
    PREVIEW_EVENT
} from './orderPreviewStore.js';

import {
    fetchSalesOrders,
    confirmOrderPayment,
    shipOrder,
    notifyArrival,
    cancelOrder,
    respondOrderCancellation
} from './orderApi.js';


import {
    normalizeSalesOrders
} from './orderSalesAdapter.js';

import { ORDER_NOTIFICATIONS_CHANGED } from '../notification/notificationMenu.js';

/**
 * 我的銷售訂單
 *
 * demo=1 / demo=multi：
 * 使用原本的前端示範資料。
 *
 * 一般模式：
 * 從後端 GET /api/orders/sales 取得正式訂單。
 *
 * 正式訂單目前只開放查看。
 * 付款、出貨與取消操作留待後續串接後端 API。
 */

// ==========================================
// 1. 原本的示範訂單
// ==========================================

const SAMPLE_ORDERS = [
    {
        id: 'DEMO-SALE001',
        status: 'processing',
        createdAt: '2026/11/16 15:30',
        buyerName: '測試買家 A',
        paymentStatus: 'unpaid',
        shipmentStatus: 'pending',
        shippingMethod: '7-ELEVEN 取貨',
        destination: '海大門市（測試）',
        recipient: '測試收件人',
        phone: '09xx-xxx-xxx',
        shippingFee: 60,
        trackingNumber: '',
        cancelStatus: 'none',
        items: [
            {
                name: '演算法參考書',
                unitPrice: 350,
                quantity: 1
            },
            {
                name: '計算機',
                unitPrice: 500,
                quantity: 1
            }
        ]
    },
    {
        id: 'DEMO-SALE002',
        status: 'processing',
        createdAt: '2026/11/16 17:00',
        buyerName: '測試買家 B',
        paymentStatus: 'unpaid',
        shipmentStatus: 'pending',
        shippingMethod: '校內面交',
        destination: '海大圖書館一樓，2026/11/20 15:00',
        recipient: '',
        phone: '',
        shippingFee: 0,
        trackingNumber: '',
        cancelStatus: 'pending',
        requestedBy: 'buyer',
        cancelReason: '臨時無法面交，希望取消交易',
        items: [
            {
                name: '二手小說',
                unitPrice: 200,
                quantity: 1
            }
        ]
    },
    {
        id: 'DEMO-SALE003',
        status: 'completed',
        createdAt: '2026/11/14 12:30',
        buyerName: '測試買家 C',
        paymentStatus: 'paid',
        shipmentStatus: 'shipped',
        shippingMethod: '全家取貨',
        destination: '基隆門市（測試）',
        recipient: '測試收件人',
        phone: '',
        shippingFee: 60,
        trackingNumber: 'DEMO-999111',
        cancelStatus: 'none',
        items: [
            {
                name: '資料結構講義',
                unitPrice: 250,
                quantity: 1
            }
        ]
    },
    {
        id: 'DEMO-SALE004',
        status: 'cancelled',
        createdAt: '2026/11/12 09:00',
        buyerName: '測試買家 D',
        paymentStatus: 'unpaid',
        shipmentStatus: 'pending',
        shippingMethod: '郵寄包裹',
        destination: '測試地址',
        recipient: '測試收件人',
        phone: '',
        shippingFee: 80,
        trackingNumber: '',
        cancelStatus: 'approved',
        cancelReason: '雙方協議取消（示範）',
        items: [
            {
                name: '英文原文書',
                unitPrice: 160,
                quantity: 1
            }
        ]
    }
];

// ==========================================
// 2. 共用顯示工具
// ==========================================

const labels = {
    processing: '貨物處理中',
    completed: '已完成',
    cancelled: '已取消'
};

const VIEW_ROLE = 'seller';

const escapeHtml = value =>
    String(value ?? '').replace(
        /[&<>"']/g,
        char => ({
            '&': '&amp;',
            '<': '&lt;',
            '>': '&gt;',
            '"': '&quot;',
            "'": '&#39;'
        }[char])
    );

const money = value =>
    `NT$${Number(value || 0).toLocaleString('zh-TW')}`;

function isMeet(order) {
    return order.shippingCode === 'meet' || order.shippingMethod === '校內面交';
}

function subtotal(order) {
    return order.items.reduce(
        (sum, item) =>
            sum + item.unitPrice * item.quantity,
        0
    );
}

function statusText(order) {
    const shipped = order.shipmentStatus === 'shipped';

    if (isMeet(order)) {
        return shipped ? '已交付' : '尚未交付';
    }

    return shipped ? '已寄出' : '尚未寄出';
}

// ==========================================
// 3. 訂單資料來源
// ==========================================

// 從網址判斷是否為示範模式
const params = new URLSearchParams(
    window.location.search
);

const demoMode =
    params.get('demo') === '1' ||
    params.get('demo') === 'multi';

// 真實訂單暫存在 JavaScript 記憶體中
// 不寫入 sessionStorage
let backendOrders = [];

let backendLoading = !demoMode;
let backendLoadError = '';
let backendLoadRevision = 0;

// 原本的卡片展開狀態
const expanded = new Set();

// 記錄示範訂單輸入的寄件編號
const previewTrackingDrafts = new Map();

let currentStatus = 'processing';
let pendingAction = null;
let backendActionBusy = false;

/**
 * 取得目前應顯示的訂單。
 *
 * 示範模式和真實訂單不混合，
 * 避免測試資料被誤認成正式交易。
 */
function allOrders() {
    return demoMode
        ? getPreviewOrders()
        : backendOrders;
}

function findOrder(id) {
    return allOrders().find(
        order => order.id === id
    );
}

/**
 * 從後端取得目前登入賣家的訂單。
 */
async function loadBackendOrders(quiet = false) {
    const revision = ++backendLoadRevision;
    const showLoading = !quiet || backendLoading || Boolean(backendLoadError);
    if (showLoading) {
        backendLoading = true;
        backendLoadError = '';
        render();
    }

    try {
        const response = await fetchSalesOrders();
        if (revision !== backendLoadRevision) return;

        // 將後端資料轉換成既有卡片使用的格式
        backendOrders = normalizeSalesOrders(response);

        backendLoading = false;
        backendLoadError = '';

        if (showLoading) notice('');
        render();

        // 通知 orderDeepLink.js：
        // 非同步資料已經載入並顯示完成。
        window.dispatchEvent(
            new Event('ntou-sales-orders-ready')
        );

    } catch (error) {
        if (revision !== backendLoadRevision || !showLoading) return;
        backendLoading = false;

        backendLoadError =
            error.status === 401
                ? '請先從後端網站登入，再查看銷售訂單。'
                : (
                    error.message ||
                    '銷售訂單載入失敗，請稍後再試。'
                );

        render();
    }
}

// ==========================================
// 4. 顯示提示訊息
// ==========================================

function notice(text, danger = false) {
    const node = document.getElementById(
        'sales-order-notice'
    );

    if (!node) {
        return;
    }

    node.textContent = text;

    node.className =
        `alert mt-3 ${
            danger ? 'alert-danger' : 'alert-info'
        }`;

    node.hidden = !text;
}

// ==========================================
// 5. 取消申請顯示
// ==========================================

function renderCancelDetail(order) {
    const entry = Array.isArray(order.cancelHistory)
        ? order.cancelHistory[0]
        : null;

    const reason =
        order.cancelReason ||
        entry?.reason;

    if (!reason) {
        return '';
    }

    const requester =
        order.requestedBy ||
        entry?.requestedBy;

    const roleName =
        requester === 'seller'
            ? '賣家'
            : requester === 'buyer'
                ? '買家'
                : '雙方';

    let state = '取消原因';

    if (order.cancelStatus === 'pending') {
        state = requester === VIEW_ROLE
            ? '取消申請待對方回覆'
            : '取消申請待回覆';

    } else if (order.cancelStatus === 'rejected') {
        state = '取消申請已拒絕';

    } else if (
        order.cancelStatus === 'approved' ||
        order.status === 'cancelled'
    ) {
        state = '取消申請已同意';
    }

    return `
        <div
            class="alert alert-light border mt-3 mb-0"
            role="status">
            ${roleName}${state}：
            ${escapeHtml(reason)}
        </div>
    `;
}

function salesCancelBadge(order) {
    if (order.status !== 'processing') {
        return '';
    }

    if (order.cancelStatus === 'pending') {
        const waitingMe =
            order.requestedBy === 'buyer';

        return `
            <span class="badge ${
                waitingMe
                    ? 'text-bg-danger'
                    : 'text-bg-light border'
            }">
                ${
                    waitingMe
                        ? '買家取消申請待回覆'
                        : '賣家取消申請中'
                }
            </span>
        `;
    }

    if (order.cancelStatus === 'rejected') {
        return `
            <span class="badge text-bg-secondary">
                ${
                    order.requestedBy === 'buyer'
                        ? '買家'
                        : '賣家'
                }取消申請已拒絕
            </span>
        `;
    }

    return '';
}

// ==========================================
// 6. 建立訂單操作按鈕
// ==========================================

function actionButton(
    order,
    action,
    title,
    classes = 'btn-outline-primary',
    disabled = false
) {
    return `
        <button
            type="button"
            class="btn btn-sm ${classes}"
            data-sales-action="${action}"
            data-order-id="${escapeHtml(order.id)}"
            ${disabled ? 'disabled' : ''}>
            ${title}
        </button>
    `;
}

// ==========================================
// 7. 顯示訂單展開詳情
// ==========================================

function details(order) {
    // 正式訂單目前只開放查看。
    // 不能透過模擬操作修改正式交易。
    const canManage = order.status === 'processing';

    const locked =
        order.cancelStatus === 'pending';

    const paymentDone =
        order.paymentStatus === 'paid';

    const shippingDone =
        order.shipmentStatus === 'shipped';

    const items = order.items.map(item => `
        <div
            class="d-flex justify-content-between gap-2 py-2 border-bottom">

            <div>
                <div class="fw-semibold">
                    ${escapeHtml(item.name)}
                </div>

                <div class="text-muted small">
                    ${money(item.unitPrice)}
                    × ${Number(item.quantity)}
                </div>
            </div>

            <span class="fw-semibold">
                ${money(item.unitPrice * item.quantity)}
            </span>
        </div>
    `).join('');

    let buttons = '';

    if (canManage) {
        buttons += `
            <div class="d-flex flex-wrap gap-2 mt-3">

        `;

        if (
            locked &&
            order.requestedBy === 'buyer'
        ) {
            buttons += actionButton(
                order,
                'approve',
                '同意取消',
                'btn-outline-danger'
            );

            buttons += actionButton(
                order,
                'reject',
                '拒絕取消',
                'btn-outline-secondary'
            );

        } else if (!locked) {
            if (!paymentDone) {
                buttons += actionButton(
                    order,
                    'payment',
                    '確認已收到款項'
                );
            }

            if (canNotifyArrival(order)) {
                buttons += actionButton(order, 'arrival', '通知到貨', 'btn-primary');
            }

            if (!shippingDone) {
                buttons += actionButton(
                    order,
                    'ship',
                    isMeet(order)
                        ? '確認交付並完成訂單'
                        : '確認已寄出',
                    'btn-primary',
                    !paymentDone
                );
            }

            if (
                !shippingDone &&
                !paymentDone &&
                !hasRequestedCancellation(order)
            ) {
                buttons += actionButton(
                    order,
                    'request-cancel',
                    '申請取消訂單',
                    'btn-outline-danger'
                );
            }
        }

        buttons += '</div>';

        if (
            !isMeet(order) &&
            !paymentDone &&
            !locked &&
            !shippingDone
        ) {
            buttons += `
                <p class="small text-muted mt-2 mb-0">
                    超商／郵寄需先確認收到匯款，
                    才可標記出貨。
                </p>
            `;
        }

        if (
            isMeet(order) &&
            !paymentDone &&
            shippingDone
        ) {
            buttons += `
                <p class="small text-muted mt-2 mb-0">
                    面交請另外確認現金付款。
                </p>
            `;
        }
    } else {
        buttons = `
            <p class="text-muted small mt-3 mb-0">
                歷史訂單僅供查看。
            </p>
        `;
    }

    // 只有示範訂單可以輸入模擬寄件編號
    
    // 已收款、未出貨且沒有待處理取消申請時，才顯示寄件編號
    const showTrackingInput =
        canManage &&
        paymentDone &&
        !isMeet(order) &&
        !shippingDone &&
        !locked;

    // 正式訂單的輸入先暫存在記憶體，確認出貨才送給後端
    const trackingValue =
        order.source === 'checkout-preview' ||
        order.source === 'backend'
            ? (previewTrackingDrafts.get(order.id) || '')
            : (order.draftTracking || '');

    return `
        <div
            class="purchase-order-detail border-top pt-3 mt-3"
            id="sales-detail-${escapeHtml(order.id)}">
      ${order.isSharedDemo ? '' : `<a class="btn btn-outline-danger btn-sm mb-3" href="./myReports.html?orderId=${encodeURIComponent(order.id)}">舉報買家</a>`}
      ${order.source === 'backend' && !order.isSharedDemo ? `<a class="btn btn-outline-secondary btn-sm mb-3" href="./messages.html?orderId=${encodeURIComponent(order.id)}">聯絡買家</a>` : ''}
      ${receiptNotice(order)}

            <h5 class="h6 fw-bold">
                商品明細
            </h5>

            ${items}

            <h5 class="h6 fw-bold mt-4">
                買家與配送資料
            </h5>

            <dl class="purchase-order-facts">

                <dt>買家</dt>
                <dd>${escapeHtml(order.buyerName)}</dd>

                <dt>運送方式</dt>
                <dd>${escapeHtml(order.shippingMethod)}</dd>

                <dt>收件／面交資訊</dt>
                <dd>${escapeHtml(
                    String(order.destination ?? '')
                        .replace(/(\d{4}-\d{2}-\d{2})T(?=\d{2}:\d{2})/, '$1 ')
                )}</dd>

                ${
                    order.recipient
                        ? `
                            <dt>收件人</dt>
                            <dd>${escapeHtml(order.recipient)}</dd>
                        `
                        : ''
                }

                ${
                    order.phone
                        ? `
                            <dt>聯絡電話</dt>
                            <dd>${escapeHtml(order.phone)}</dd>
                        `
                        : ''
                }

                <dt>付款狀態</dt>
                <dd>
                    ${
                        paymentDone
                            ? '已付款（賣家確認）'
                            : '尚未付款'
                    }
                </dd>

                <dt>
                    ${
                        isMeet(order)
                            ? '交付狀態'
                            : '寄件狀態'
                    }
                </dt>

                <dd>${statusText(order)}</dd>

                ${
                    order.trackingNumber
                        ? `
                            <dt>寄件編號</dt>
                            <dd>
                                ${escapeHtml(order.trackingNumber)}
                            </dd>
                        `
                        : ''
                }

            </dl>

            ${
                showTrackingInput
                    ? `
                        <div class="mt-3">
                            <label
                                class="form-label small fw-semibold"
                                for="tracking-${escapeHtml(order.id)}">
                                寄件編號（確認出貨前必填）
                            </label>

                            <input
                                id="tracking-${escapeHtml(order.id)}"
                                class="form-control form-control-sm"
                                maxlength="80"
                                data-tracking-id="${escapeHtml(order.id)}"
                                placeholder="請輸入實際寄件編號"
                                value="${escapeHtml(trackingValue)}"
                            />
                        </div>
                    `
                    : ''
            }

            <h5 class="h6 fw-bold mt-4">
                金額明細
            </h5>

            <div class="d-flex justify-content-between mb-1">
                <span>商品小計</span>
                <span>${money(subtotal(order))}</span>
            </div>

            <div class="d-flex justify-content-between mb-1">
                <span>運費</span>
                <span>${money(order.shippingFee)}</span>
            </div>

            <div
                class="d-flex justify-content-between border-top pt-2 fw-bold">
                <span>訂單總額</span>
                <span>
                    ${money(
                        order.source === 'backend'
                            ? order.totalAmount
                            : subtotal(order) + order.shippingFee
                    )}
                </span>
            </div>

            ${renderCancelDetail(order)}
            ${buttons}
        </div>
    `;
}

// ==========================================
// 8. 建立單張訂單卡片
// ==========================================

function renderOrder(order) {
    const first = order.items[0];

    const isExpanded =
        expanded.has(order.id);

    const extra =
        order.items.length > 1
            ? `，另有 ${order.items.length - 1} 種商品`
            : '';

    const statusClass =
        order.status === 'processing'
            ? 'text-bg-warning'
            : order.status === 'completed'
                ? 'text-bg-success'
                : 'text-bg-danger';

    const total =
        order.source === 'backend'
            ? order.totalAmount
            : subtotal(order) + order.shippingFee;

    return `
        <article
            class="card border purchase-order-card mb-3">

            <div class="card-body">

                <div
                    class="d-flex justify-content-between align-items-start gap-2 flex-wrap">

                    <div>
                        <div class="fw-bold">
                            訂單 #${escapeHtml(order.id)} <span class="badge text-bg-secondary">${order.isAuction ? "競標" : "直購"}</span>

                            ${
                                order.isSharedDemo
                                    ? `
                                        <span
                                            class="badge text-bg-light border ms-1">
                                            模擬範例
                                        </span>
                                    `
                                    : ''
                            }
                        </div>

                        <div class="small text-muted mt-1">
                            ${escapeHtml(order.createdAt)}
                            · 買家：
                            ${escapeHtml(order.buyerName)}
                        </div>
                    </div>

                    <div class="d-flex gap-1 flex-wrap">

                        <span class="badge ${statusClass}">
                            ${escapeHtml(
                                labels[order.status] || order.status
                            )}
                        </span>

                        ${salesCancelBadge(order)}

                    </div>
                </div>

                <div class="mt-3">
                    ${escapeHtml(first.name)}
                    × ${Number(first.quantity)}
                    ${extra}
                </div>

                <div
                    class="d-flex justify-content-between gap-2 align-items-center mt-2 flex-wrap">

                    <span class="small text-muted">
                        ${escapeHtml(order.shippingMethod)}
                        · ${
                            order.paymentStatus === 'paid'
                                ? '已付款'
                                : '尚未付款'
                        }
                        · ${statusText(order)}
                    </span>

                    <strong>${money(total)}</strong>
                </div>

        ${order.source === "backend" && order.status !== "cancelled"
          ? `<order-review data-id="${escapeHtml(order.id)}"></order-review>` : ""}
                <button
                    type="button"
                    class="btn btn-outline-secondary btn-sm w-100 mt-3"
                    data-sales-toggle="${escapeHtml(order.id)}"
                    aria-expanded="${isExpanded}"
                    aria-controls="sales-detail-${escapeHtml(order.id)}">

                    ${
                        isExpanded
                            ? '收合訂單詳情'
                            : '展開訂單詳情'
                    }

                    <i
                        class="bi bi-chevron-${
                            isExpanded ? 'up' : 'down'
                        } ms-1">
                    </i>
                </button>

                ${isExpanded ? details(order) : ''}

            </div>
        </article>
    `;
}

// ==========================================
// 9. 依照訂單狀態顯示列表
// ==========================================

function render() {
    const list =
        document.getElementById('sales-order-list');

    if (!list) {
        return;
    }

    if (backendLoading) {
        list.innerHTML = `
            <div class="alert alert-light border">
                正在載入銷售訂單…
            </div>
        `;

    } else if (backendLoadError) {
        list.innerHTML = `
            <div class="alert alert-danger" role="alert">
                銷售訂單載入失敗，
                請確認登入狀態及後端連線。
            </div>
        `;

        notice(backendLoadError, true);

    } else {
        const found = allOrders().filter(
            order => order.status === currentStatus
        );

        list.innerHTML = found.length
            ? found.map(renderOrder).join('')
            : `
                <div class="alert alert-light border">
                    這個分類目前沒有訂單。
                </div>
            `;
    }

    document
        .querySelectorAll(
            '#sales-order-tabs [data-sales-status]'
        )
        .forEach(button => {

            const active =
                button.dataset.salesStatus === currentStatus;

            button.classList.toggle('active', active);

            button.setAttribute(
                'aria-pressed',
                String(active)
            );
        });
}

// ==========================================
// 10. 示範訂單操作 Modal
// ==========================================

function openConfirm(order, action) {
    let description = '';

    if (action === 'payment') {
        description =
            '請確認您已實際收到買家的款項，' +
            '確定標記為「已付款」嗎？';

    } else if (action === 'ship') {

        if (order.cancelStatus === 'pending') {
            return notice(
                '取消申請尚未處理，不可出貨。',
                true
            );
        }

        if (order.paymentStatus !== 'paid') {
            return notice(
                '請先確認已收款。',
                true
            );
        }

        const tracking =
            order.source === 'checkout-preview' ||
            order.source === 'backend'
                ? previewTrackingDrafts.get(order.id) || ''
                : order.draftTracking || '';

        if (!isMeet(order) && !tracking.trim()) {
            return notice(
                '請先填寫寄件編號。',
                true
            );
        }

        description = isMeet(order)
            ? '請確認已收款，且已當面將商品交給買家。確認後訂單會立即完成，雙方可開始評價，無法再透過一般流程取消。'
            : `請確認商品已寄出，寄件編號為「${tracking}」。確認後無法透過一般流程取消。`;

    } else if (action === 'request-cancel') {

        if (
            order.paymentStatus === 'paid' ||
            order.shipmentStatus !== 'pending'
        ) {
            notice('已付款或已交付的訂單不能申請取消。', true);
            return;
        }

        if (hasRequestedCancellation(order)) {
            return notice(
                '這張訂單已提出過取消申請，不可再申請。',
                true
            );
        }

        description =
            '每張訂單只能申請取消一次，送出後由買家同意或拒絕；' +
            '若遭拒絕就不能再次申請。請確認原因後送出。';

    } else if (action === 'approve') {
        description =
            '同意買家的取消申請？正式訂單將由後端取消並恢復庫存。';

    } else if (action === 'reject') {
        description =
            '拒絕買家的取消申請？訂單將恢復一般處理狀態。';
    }

    pendingAction = {
        id: order.id,
        action
    };

    document.getElementById(
        'salesActionModalTitle'
    ).textContent =
        `訂單 #${order.id} — 確認操作`;

    document.getElementById(
        'sales-action-description'
    ).textContent = description;

    document.getElementById(
        'sales-action-reason-wrapper'
    ).hidden = action !== 'request-cancel';

    document.getElementById(
        'sales-action-reason'
    ).value = '';

    const button = document.getElementById(
        'sales-action-confirm'
    );

    button.textContent = action === 'ship' && isMeet(order) ? '確認交付並完成訂單' : '確認';
    button.className =
        `btn ${
            action === 'approve' ||
            action === 'request-cancel'
                ? 'btn-danger'
                : 'btn-primary'
        }`;

    window.bootstrap.Modal
        .getOrCreateInstance(
            document.getElementById(
                'salesActionModal'
            )
        )
        .show();
}

// ==========================================
// 11. 執行示範訂單操作
// ==========================================


/**
 * 執行賣家的正式訂單操作。
 * 資料庫更新由後端負責，前端只發送請求並重新讀取結果。
 */
async function handleBackendSalesAction(order, action) {

    if (backendActionBusy || order.source !== 'backend') {
        return;
    }

    const reason = document.getElementById(
        'sales-action-reason'
    ).value.trim();

    const tracking = (
        previewTrackingDrafts.get(order.id) || ''
    ).trim();

    const button = document.getElementById(
        'sales-action-confirm'
    );

    const modal = document.getElementById(
        'salesActionModal'
    );

    // 驗證取消原因
    if (action === 'request-cancel') {
        if (!reason || reason.length > 200) {
            notice('取消原因必須為 1～200 字。', true);
            return;
        }

        if (
            order.paymentStatus === 'paid' ||
            order.shipmentStatus !== 'pending' ||
            hasRequestedCancellation(order)
        ) {
            notice('目前訂單不能提出取消申請。', true);
            return;
        }
    }

    // 驗證交付／寄件條件
    if (action === 'ship') {
        if (order.paymentStatus !== 'paid') {
            notice('請先確認收款。', true);
            return;
        }

        if (
            !isMeet(order) &&
            (!tracking || tracking.length > 100)
        ) {
            notice('物流追蹤碼必須為 1～100 字。', true);
            return;
        }
    }

    // 避免快速點擊造成重複請求
    backendActionBusy = true;
    button.disabled = true;

    try {
        if (action === 'payment') {

            await confirmOrderPayment(order.id);

        } else if (action === 'ship') {

            await shipOrder(order.id, {
                trackingNumber: isMeet(order) ? '' : tracking
            });

        } else if (action === 'request-cancel') {

            await cancelOrder(order.id, { reason });

        } else if (
            action === 'approve' ||
            action === 'reject'
        ) {

            await respondOrderCancellation(order.id, action);

        } else {
            throw new Error('不支援的訂單操作');
        }

        // 成功後關閉視窗
        window.bootstrap.Modal.getInstance(modal)?.hide();

        pendingAction = null;
        previewTrackingDrafts.delete(order.id);

        // 重新讀取資料庫中的正式訂單
        await loadBackendOrders();

        if (backendLoadError) {
            notice(
                '操作成功，但重新載入訂單失敗，請重新整理。',
                true
            );
        } else {
            notice(action === 'ship' && isMeet(order)
                ? '面交已完成，請至「已完成」查看訂單。'
                : '訂單狀態已更新。');
        }

    } catch (error) {

        // 網路錯誤時，後端可能已完成操作
        // 先重新查詢，避免使用者重複提交
        window.bootstrap.Modal.getInstance(modal)?.hide();
        pendingAction = null;

        await loadBackendOrders();

        notice(
            `操作結果尚未確認：${error.message || '請重新整理確認訂單狀態'}。請勿直接重複提交。`,
            true
        );

    } finally {

        backendActionBusy = false;
        button.disabled = false;
    }
}


function completeAction(event) {
    event.preventDefault();

    if (!pendingAction || backendActionBusy) {
        return;
    }

    const order = findOrder(pendingAction.id);

    if (!order || order.status !== 'processing') {
        return;
    }

    const action = pendingAction.action;

    // 正式訂單走後端 API
    if (order.source === 'backend') {
        void handleBackendSalesAction(order, action);
        return;
    }

    // 下方保留原本的 checkout-preview 模擬操作
    if (order.source === 'checkout-preview') {
        try {
            const options = {};

            if (action === 'ship') {
                options.trackingNumber =
                    previewTrackingDrafts.get(order.id) || '';
            }

            if (action === 'request-cancel') {
                options.reason = document.getElementById(
                    'sales-action-reason'
                ).value.trim();
            }

            applyPreviewAction(
                order.id,
                'seller',
                action,
                options
            );

        } catch (error) {
            notice(error.message, true);
            return;
        }

        window.bootstrap.Modal
            .getInstance(
                document.getElementById(
                    'salesActionModal'
                )
            )
            .hide();

        pendingAction = null;

        notice(
            '已更新共用前端測試訂單；切換買家視角可看到相同狀態。'
        );

        render();
        return;
    }

    // 保留原本舊版示範資料的操作方式
    if (
        action === 'payment' &&
        order.paymentStatus === 'unpaid'
    ) {
        order.paymentStatus = 'paid';

    } else if (
        action === 'ship' &&
        order.shipmentStatus === 'pending' &&
        order.cancelStatus !== 'pending'
    ) {
        if (
            !isMeet(order) &&
            (
                order.paymentStatus !== 'paid' ||
                !order.draftTracking?.trim()
            )
        ) {
            return notice(
                '出貨條件未符合。',
                true
            );
        }

        order.shipmentStatus = 'shipped';
        if (isMeet(order)) {
            order.status = 'completed';
            order.completedAt = order.shippedAt = new Date().toISOString();
        }

        order.trackingNumber = isMeet(order)
            ? ''
            : order.draftTracking.trim();

    } else if (
        action === 'request-cancel' &&
        order.shipmentStatus === 'pending' &&
        !hasRequestedCancellation(order)
    ) {
        const reason = document.getElementById(
            'sales-action-reason'
        ).value.trim();

        if (!reason) {
            notice('請輸入取消原因。', true);
            return;
        }

        order.cancelStatus = 'pending';
        order.requestedBy = 'seller';
        order.cancelReason = reason;

        order.cancelHistory = [{
            requestedBy: 'seller',
            reason,
            requestedAt: new Date().toISOString(),
            result: 'pending',
            respondedBy: null,
            respondedAt: null
        }];

    } else if (
        action === 'approve' &&
        order.cancelStatus === 'pending' &&
        order.requestedBy === 'buyer' &&
        order.shipmentStatus === 'pending'
    ) {
        order.status = 'cancelled';
        order.cancelStatus = 'approved';

        if (order.cancelHistory?.[0]) {
            order.cancelHistory[0].result = 'approved';
            order.cancelHistory[0].respondedBy = 'seller';
            order.cancelHistory[0].respondedAt =
                new Date().toISOString();
        }

    } else if (
        action === 'reject' &&
        order.cancelStatus === 'pending' &&
        order.requestedBy === 'buyer'
    ) {
        order.cancelStatus = 'rejected';

        if (order.cancelHistory?.[0]) {
            order.cancelHistory[0].result = 'rejected';
            order.cancelHistory[0].respondedBy = 'seller';
            order.cancelHistory[0].respondedAt =
                new Date().toISOString();
        }

    } else {
        notice(
            '目前訂單狀態不允許這個操作。',
            true
        );
        return;
    }

    window.bootstrap.Modal
        .getInstance(
            document.getElementById(
                'salesActionModal'
            )
        )
        .hide();

    pendingAction = null;

    notice(
        '前端示範狀態已更新（重新整理會還原），沒有更新真實訂單。'
    );

    render();
}

// ==========================================
// 12. 初始化
// ==========================================

function init() {
    // 只有示範模式才建立示範訂單
    if (demoMode) {
        initializeSharedSalesDemos(SAMPLE_ORDERS);
    }

    // 訂單分類頁籤
    document
        .querySelectorAll(
            '#sales-order-tabs [data-sales-status]'
        )
        .forEach(button => {

            button.addEventListener('click', () => {
                currentStatus =
                    button.dataset.salesStatus;

                if (!backendLoadError) {
                    notice('');
                }

                render();
            });
        });

    
    // 記錄模擬訂單與正式訂單的寄件編號輸入
    document.getElementById('sales-order-list')
        ?.addEventListener('input', event => {

            const input = event.target.closest(
                '[data-tracking-id]'
            );

            if (!input) {
                return;
            }

            const order = findOrder(
                input.dataset.trackingId
            );

            if (
                order?.source === 'checkout-preview' ||
                order?.source === 'backend'
            ) {
                // 暫存寄件編號，尚未送出到後端
                previewTrackingDrafts.set(
                    order.id,
                    input.value
                );

            } else if (
                order &&
                order.source !== 'backend'
            ) {
                order.draftTracking = input.value;
            }
    });

    // 訂單展開與操作按鈕
    document.getElementById('sales-order-list')
        ?.addEventListener('click', async event => {

            const toggle = event.target.closest(
                '[data-sales-toggle]'
            );

            if (toggle) {
                const id = toggle.dataset.salesToggle;

                if (expanded.has(id)) {
                    expanded.delete(id);
                } else {
                    expanded.add(id);
                }

                render();
                return;
            }

            const button = event.target.closest(
                '[data-sales-action]'
            );

            if (!button) {
                return;
            }

            const order = findOrder(
                button.dataset.orderId
            );

            
            if (order && !backendActionBusy) {
                if (button.dataset.salesAction === 'arrival') {
                    if (!canNotifyArrival(order)) return;
                    const message = '請先查詢物流，確認買家已取件或簽收。僅送達超商不算取件。\n' +
                        '送出後將通知買家，7 天後若無異議將自動完成訂單。無法重複通知。\n' +
                        '已確認買家取件或簽收，確定通知到貨？';
                    if (!window.confirm(message)) return;
                    backendActionBusy = true;
                    button.disabled = true;
                    try {
                        await notifyArrival(order.id);
                        await loadBackendOrders();
                        notice('已通知買家，7 天倒數已開始。');
                    } catch (error) {
                        await loadBackendOrders(true);
                        notice(error.message || '通知失敗，請重新確認訂單狀態。', true);
                    } finally {
                        backendActionBusy = false;
                        button.disabled = false;
                    }
                    return;
                }
                openConfirm(
                    order,
                    button.dataset.salesAction
                );
            }

        });

    document.getElementById('sales-action-form')
        ?.addEventListener(
            'submit',
            completeAction
        );

    // 示範模式維持原本的更新事件
    if (demoMode) {
        window.addEventListener(
            PREVIEW_EVENT,
            render
        );
    }

    render();

    // 只有一般模式呼叫真實後端 API
    if (!demoMode) {
        loadBackendOrders();

        // 即時更新列表，操作中的訂單會在操作完成後重新讀取。
        window.addEventListener(ORDER_NOTIFICATIONS_CHANGED, () => {
            if (!backendActionBusy) loadBackendOrders(true);
        });
    }
}

window.addEventListener(
    'DOMContentLoaded',
    init
);
