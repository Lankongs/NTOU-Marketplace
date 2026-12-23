import { deliverySummary } from './deliverySummary.js';
import { createPreviewOrders } from './orderPreviewStore.js';
import {
    buildCreateOrderRequest,
    buildEstimateOrderRequest,
    buildConfirmedCreateOrderRequest,
    assertConfirmedPricesUnchanged
} from './orderCheckoutRequest.js';

import {
    createOrder,
    fetchCheckoutSubmissionStatus,
    abandonCheckoutSubmission
} from './orderApi.js';
import { api } from '../auth/api.js';

import {
    fetchCheckoutPreview,
    fetchCheckoutEstimate
} from './orderCheckoutPreviewApi.js';
import { renderListSkeleton, markBusy } from '../loading/index.js';

/**
 * 結帳頁
 *
 * 示範模式：使用前端模擬訂單，不呼叫後端。
 * 正式模式：準備真正的訂單請求。
 *
 * 安全設定：
 * 未確認獨立測試環境前，不允許真正送出訂單。
 */
const ENABLE_REAL_CHECKOUT = true;

// 同一次結帳的識別碼與請求內容
const auctionId = new URLSearchParams(window.location.search).get('auction');
const CHECKOUT_ATTEMPT_KEY = 'ntou_checkout_attempt_v1' + (auctionId ? ':auction:' + auctionId : '');
// 真實 MongoDB 並發測試完成前保持 false。
const ENABLE_UUID_ABANDONMENT = true;
// 自動取消與後端必須同時啟用；安全驗證完成後才一起開啟。
const UUID_AUTO_CANCEL_AFTER_MS = 60_000;
const UUID_RECHECK_INTERVAL_MS = 10_000;
let automaticRecoveryInFlight = false;

const METHODS = {
    meet: '校內面交',
    seven: '7-ELEVEN 取貨',
    family: '全家取貨',
    post: '郵寄'
};

const STORE_MAPS = {
    seven: 'https://emap.pcsc.com.tw/',
    family: 'https://www.family.com.tw/Marketing/zh/Map'
};

// ==========================================
// 1. 前端示範資料
// ==========================================

const demo = {
    items: [
        {
            productId: 'demo-book',
            sellerId: 'demo-a',
            sellerName: '海大同學 A',
            name: '演算法參考書',
            price: 350,
            quantity: 1,
            image: '',
            shippingMethods: [
                'meet', 'seven', 'family', 'post'
            ]
        },
        {
            productId: 'demo-calculator',
            sellerId: 'demo-a',
            sellerName: '海大同學 A',
            name: '工程計算機',
            price: 500,
            quantity: 1,
            image: '',
            shippingMethods: [
                'meet', 'seven', 'family'
            ]
        }
    ],
    sellerFees: {
        'demo-a': {
            meet: 0,
            seven: 36,
            family: 36,
            post: 90
        }
    }
};

const multiSellerDemo = {
    items: [
        ...demo.items,
        {
            productId: 'demo-mouse',
            sellerId: 'demo-b',
            sellerName: '海大同學 B',
            name: '二手滑鼠',
            price: 220,
            quantity: 1,
            image: '',
            shippingMethods: [
                'seven', 'family', 'post'
            ]
        }
    ],
    sellerFees: {
        ...demo.sellerFees,
        'demo-b': {
            meet: 0,
            seven: 65,
            family: 65,
            post: 70
        }
    }
};

// ==========================================
// 2. 共用工具
// ==========================================

const escapeHTML = value =>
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
    `NT$${Number(value).toLocaleString('zh-TW')}`;

const notice = document.querySelector('#checkout-notice');
const sellerContainer = document.querySelector('#checkout-sellers');
const summary = document.querySelector('#checkout-summary-lines');
const submit = document.querySelector('#checkout-submit');
const confirmButton = document.querySelector('#checkout-preview-confirm');
// 重新查詢上一筆結帳結果
const recheckButton = document.createElement('button');

recheckButton.type = 'button';
// 有未確認的結帳時，在原本「確認訂單」的位置顯示狀態確認。
// 沿用原本的 UUID 查詢與安全重試流程，不會產生新的 UUID。
recheckButton.className = 'btn btn-outline-primary w-100 py-2';
recheckButton.textContent = '重新確認訂單狀態';
recheckButton.hidden = true;

submit.insertAdjacentElement('afterend', recheckButton);


const demoMode = new URLSearchParams(
    window.location.search
).get('demo');

const isDemo = !auctionId && (demoMode === '1' || demoMode === 'multi');

let checkout = {
    items: [],
    sellerFees: {}
};

// 防止連續點擊確認下單
let submitting = false;
let checkoutCompleted = false;
// 上一次查詢是否確認為 404
let lastSubmissionNotFound = false;


let officialPreview = null;
let officialPreviewRequestJson = null;
// 即時試算結果，獨立於正式結帳預覽
let estimatePreview = null;
// 用來防止舊的 API 回應覆蓋最新金額
let estimateRevision = 0;
// 即時試算狀態：idle、loading、success、error
let estimateStatus = 'idle';

// 結帳資料版本編號。
// 每次修改配送資料，就增加版本。
let checkoutDataVersion = 0;

/**
 * 讓先前取得的正式結帳預覽失效。
 *
 * 示範模式不受影響。
 */
function invalidateOfficialPreview() {
    if (isDemo) {
        return;
    }

    checkoutDataVersion++;

    officialPreview = null;
    officialPreviewRequestJson = null;

    confirmButton.disabled = true;
}


// ==========================================
// 3. 讀取待結帳商品
// ==========================================

if (isDemo) {
    checkout = demoMode === 'multi'
        ? multiSellerDemo
        : demo;
} else if (auctionId) {
    const back = document.querySelector('#checkout-back');
    if (back) back.textContent = '返回競標商品';
    try {
        checkout = await api('/api/orders/auction/' + encodeURIComponent(auctionId));
    } catch (error) {
        checkout.error = error.status === 409
            ? '此商品尚未得標或已下單，請確認購買訂單。'
            : '無法載入得標資料，請確認登入狀態後重新整理。';
    }
} else {
    try {
        const saved = sessionStorage.getItem(
            'checkoutSelection'
        );

        if (saved) {
            checkout = JSON.parse(saved);
        }
    } catch {
        checkout = {
            items: [],
            sellerFees: {}
        };
    }
}

// ==========================================
// 4. 按賣家分組
// ==========================================

const groups = new Map();
let invalidCheckoutItemCount = 0;

for (
    const item of
    Array.isArray(checkout.items) ? checkout.items : []
) {
    if (!item || typeof item !== 'object') {
        invalidCheckoutItemCount++;
        continue;
    }

    const quantity = Number(item.quantity);
    const price = Number(item.price);

    if (
        !item.sellerId ||
        !item.productId ||
        !Number.isSafeInteger(quantity) ||
        quantity < 1 ||
        !Number.isFinite(price) ||
        price < 0
    ) {
        invalidCheckoutItemCount++;
        continue;
    }

    if (!groups.has(item.sellerId)) {
        groups.set(item.sellerId, {
            sellerId: item.sellerId,
            name: item.sellerName || '賣家',
            items: [],
            method: '',
            fees: checkout.sellerFees?.[item.sellerId] || {},
            common: []
        });
    }

    groups.get(item.sellerId).items.push({
        ...item,
        quantity,
        price
    });
}

for (const group of groups.values()) {
    const validLists = group.items.map(
        item =>
            Array.isArray(item.shippingMethods)
                ? item.shippingMethods
                : []
    );

    group.common = Object.keys(METHODS).filter(
        method =>
            validLists.every(
                list => list.includes(method)
            ) &&
            (
                !isDemo ||
                (
                    group.fees[method] !== '' &&
                    group.fees[method] != null &&
                    Number.isFinite(Number(group.fees[method])) &&
                    Number(group.fees[method]) >= 0
                )
            )
    );

    group.category = group.common.includes('meet')
        ? 'meet'
        : (
            group.common.includes('post') &&
            !group.common.some(
                method =>
                    method === 'seven' ||
                    method === 'family'
            )
        )
            ? 'post'
            : group.common.some(
                method =>
                    method === 'seven' ||
                    method === 'family'
            )
                ? 'store'
                : '';

    group.method =
        group.category === 'store'
            ? ''
            : group.category;
}

const sellers = [...groups.values()];
const shippingDrafts = new Map();

// ==========================================
// 5. 初始提示
// ==========================================

notice.hidden =
    sellers.length > 0 &&
    invalidCheckoutItemCount === 0;

notice.className = invalidCheckoutItemCount > 0
    ? 'alert alert-danger'
    : 'alert alert-info';

notice.textContent = invalidCheckoutItemCount > 0
    ? `有 ${invalidCheckoutItemCount} 筆商品資料異常，` +
      '為避免漏掉商品，本次無法結帳。' +
      '請返回購物車重新確認。'
    : sellers.length === 0
        ? checkout.error || '目前沒有待結帳商品，請先回購物車勾選商品後再進入結帳。'
        : '';

document.querySelector('#checkout-back')
    ?.addEventListener('click', () => {
        window.location.assign(auctionId ? 'cardInfo.html?id=' + encodeURIComponent(auctionId) : 'cart.html');
    });

function showNotice(message, type = 'info') {
    notice.textContent = message;
    notice.className = `alert alert-${type}`;
    notice.hidden = !message;
}
// 是否存在尚未確認結果的正式結帳
function hasUnconfirmedCheckout() {
    if (isDemo) {
        return false;
    }

    try {
        return sessionStorage.getItem(
            CHECKOUT_ATTEMPT_KEY
        ) !== null;
    } catch {
        // 暫存無法讀取時，保守禁止重新下單
        return true;
    }
}

// ==========================================
// 6. 產生配送表單
// ==========================================

function updateMeetingTimeMin() {
    const now = new Date();

    // 產生符合 datetime-local 的本地時間格式
    function pad(value) {
        return String(value).padStart(2, '0');
    }

    const minTime =
        `${now.getFullYear()}-` +
        `${pad(now.getMonth() + 1)}-` +
        `${pad(now.getDate())}T` +
        `${pad(now.getHours())}:` +
        `${pad(now.getMinutes())}`;

    // 每位賣家可能都有自己的面交時間欄位
    sellerContainer.querySelectorAll(
        'input[name="meetingTime"]'
    ).forEach(input => {
        input.min = minTime;
    });
}


function shippingFields(method, id) {
    const field = (
        label,
        name,
        placeholder = '',
        type = 'text'
    ) => `
        <div class="col-12 col-md-6">
            <label
                class="form-label"
                for="${id}-${name}">
                ${label}
                <span class="text-danger">*</span>
            </label>
            <input
                class="form-control"
                required
                id="${id}-${name}"
                name="${name}"
                type="${type}"
                placeholder="${escapeHTML(placeholder)}">
        </div>
    `;

    if (method === 'meet') {
        return `
            <p class="small text-muted">
                請先與賣家約好地點及時間。
            </p>
            <div class="row g-3">
                ${field('面交地點', 'meetingPlace', '例如：海大圖書館一樓')}
                ${field('面交時間', 'meetingTime', '', 'datetime-local')}
            </div>
        `;
    }

    if (method === 'seven' || method === 'family') {
        return `
            <p class="small">
                <a
                    target="_blank"
                    rel="noopener noreferrer"
                    href="${STORE_MAPS[method]}">
                    開啟${METHODS[method]}官方門市地圖
                </a>
                （查詢後手動填寫）
            </p>
            <div class="row g-3">
                ${field('門市名稱', 'storeName')}
                ${field('門市店號', 'storeCode')}
                ${field('門市地址', 'storeAddress')}
                ${field('收件人姓名', 'recipientName')}
                ${field('聯絡電話', 'phone', '', 'tel')}
            </div>
        `;
    }

    if (method === 'post') {
        return `
            <div class="row g-3">
                ${field('收件人姓名', 'recipientName')}
                ${field('聯絡電話', 'phone', '', 'tel')}
                ${field('郵遞區號', 'postalCode')}
                ${field('完整收件地址', 'address')}
            </div>
        `;
    }

    return `
        <div class="text-danger">
            此賣家的商品沒有共同支援的配送方式，
            請返回購物車調整商品或分開結帳。
        </div>
    `;
}

// ==========================================
// 7. 產生單一賣家卡片
// ==========================================

function renderGroup(group, index) {
    const id = `seller-${index}`;

    const subtotal = group.items.reduce(
        (sum, item) =>
            sum + item.price * item.quantity,
        0
    );

    const itemsHTML = group.items.map(item => `
        <div class="d-flex align-items-center gap-3 py-3 border-bottom">
            <div class="checkout-product-photo">
                ${
                    item.image
                        ? `<img
                            alt="${escapeHTML(item.name)}"
                            src="${escapeHTML(item.image)}">`
                        : ''
                }
            </div>
            <div class="flex-grow-1">
                <div class="fw-semibold">
                    ${escapeHTML(item.name)}
                </div>
                <div class="small text-muted">
                    ${money(item.price)} × ${item.quantity}
                </div>
            </div>
            <strong>
                ${money(item.price * item.quantity)}
            </strong>
        </div>
    `).join('');

    const hasStore = group.common.some(
        method =>
            method === 'seven' ||
            method === 'family'
    );

    const categories = [
        ...(
            group.common.includes('meet')
                ? [{
                    key: 'meet',
                    label: isDemo
                        ? `校內面交（${money(group.fees.meet)}）`
                        : '校內面交'
                }]
                : []
        ),
        ...(
            hasStore
                ? [{
                    key: 'store',
                    label: '超商取貨'
                }]
                : []
        ),
        ...(
            group.common.includes('post')
                ? [{
                    key: 'post',
                    label: isDemo
                        ? `郵寄（${money(group.fees.post)}）`
                        : '郵寄'
                }]
                : []
        )
    ];

    const methodsHTML = categories.map(entry => `
        <label class="form-check form-check-inline mb-2">
            <input
                class="form-check-input"
                type="radio"
                name="${id}-category"
                value="${entry.key}"
                data-delivery-category
                ${group.category === entry.key ? 'checked' : ''}>
            <span class="form-check-label">
                ${entry.label}
            </span>
        </label>
    `).join('');

    const brandsHTML = group.category === 'store'
        ? `
            <div class="checkout-store-choices rounded-3 p-3 mb-3">
                <div class="fw-semibold mb-2">
                    請選擇取貨超商
                </div>
                ${
                    ['seven', 'family']
                        .filter(method => group.common.includes(method))
                        .map(method => `
                            <label class="form-check form-check-inline mb-2">
                                <input
                                    class="form-check-input"
                                    type="radio"
                                    name="${id}-brand"
                                    value="${method}"
                                    data-store-brand
                                    ${group.method === method ? 'checked' : ''}>
                                <span class="form-check-label">
                                   ${METHODS[method]}${isDemo
                                        ? `（${money(group.fees[method])}）`
                                        : ''}
                                </span>
                            </label>
                        `).join('')
                }
                <p class="small text-muted mb-0">
                    選擇品牌後，才會顯示對應門市資料。
                </p>
            </div>
        `
        : '';

    const formContent = group.method
        ? shippingFields(group.method, id)
        : group.category === 'store'
            ? '<p class="text-muted mb-0">請先選擇 7-ELEVEN 或全家。</p>'
            : shippingFields('', id);

    const payment = group.method === 'meet'
        ? '面交現金'
        : group.method
            ? '銀行匯款（賣家下單後提供匯款資訊）'
            : '選擇運送方式後顯示';

    return `
        <article
            class="card shadow-sm border-0 mb-4 checkout-seller-group"
            data-seller-index="${index}">
            <div class="card-body p-4">
                <h2 class="h5 fw-bold">
                    賣家：${escapeHTML(group.name)}
                </h2>

                ${itemsHTML}

                <div class="d-flex justify-content-between my-3">
                    <span>商品小計</span>
                    <strong data-seller-subtotal>
                        ${isDemo ? money(subtotal) : '—'}
                    </strong>
                </div>

                ${!isDemo ? `
                    <p class="small text-muted">
                        上方單價僅供參考，
                        正式價格以後端試算結果為準。
                    </p>
                ` : ''}

                <h3 class="h6 fw-bold mt-4">
                    運送方式
                </h3>

                <p class="text-muted small">
                    同一張訂單只選擇一種運送方式，運費只收一次。
                    超商品牌在這裡選擇。
                </p>

                <div class="mb-2">
                    ${
                        methodsHTML ||
                        '<p class="text-danger">無共同配送方式，請返回購物車調整商品。</p>'
                    }
                </div>

                ${brandsHTML}

                <form class="checkout-seller-form" novalidate>
                    <div class="checkout-form-panel p-3 rounded-3 mb-3">
                        <h3 class="h6 fw-bold mb-3">
                            ${
                                group.method
                                    ? METHODS[group.method] + '資訊'
                                    : '配送資訊'
                            }
                        </h3>
                        ${formContent}
                    </div>
                </form>

                <h3 class="h6 fw-bold">
                    付款方式
                </h3>
                <p>${payment}</p>
            </div>
        </article>
    `;
}

// ==========================================
// 8. 保留配送表單暫存值
// ==========================================

function rememberShippingFields(article, group) {
    if (!article || !group.method) {
        return;
    }

    const values = {};

    article.querySelectorAll(
        'form.checkout-seller-form [name]'
    ).forEach(input => {
        values[input.name] = input.value;
    });

    shippingDrafts.set(
        JSON.stringify([group.sellerId, group.method]),
        values
    );
}

function restoreShippingFields(article, group) {
    if (!article || !group.method) {
        return;
    }

    const values = shippingDrafts.get(
        JSON.stringify([group.sellerId, group.method])
    ) || {};

    article.querySelectorAll(
        'form.checkout-seller-form [name]'
    ).forEach(input => {
        if (Object.hasOwn(values, input.name)) {
            input.value = values[input.name];
        }
    });
}

// ==========================================
// 9. 渲染賣家卡片
// ==========================================

function renderSellers() {
    markBusy(sellerContainer, false);
    sellerContainer.innerHTML = sellers.length
        ? sellers.map(renderGroup).join('')
        : `
            <div class="alert alert-warning">
                ${auctionId ? '請確認得標狀態或查看購買訂單。' : '沒有可結帳的商品，請返回購物車重新選取。'}
            </div>
        `;

    if (auctionId && sellers.length) {
        const reminder = document.createElement('p');
        reminder.className = 'alert alert-info';
        reminder.textContent = '請於得標後 72 小時內下單。逾時將送交管理員確認，仍可補下單。';
        sellerContainer.prepend(reminder);
    }

    // 設定所有面交時間的最小值
    updateMeetingTimeMin();
    // 使用事件委派，不影響其他賣家的表單
    sellerContainer.addEventListener('change', event => {
        const input = event.target;

        if (!input.matches(
            '[data-delivery-category], [data-store-brand]'
        )) {
            return;
        }

        const article = input.closest(
            '[data-seller-index]'
        );

        if (!article) {
            return;
        }

        const index = Number(
            article.dataset.sellerIndex
        );

        const group = sellers[index];

        rememberShippingFields(article, group);

        if (input.matches('[data-delivery-category]')) {
            group.category = input.value;

            group.method = input.value === 'store'
                ? ''
                : input.value;

        } else if (input.matches('[data-store-brand]')) {
            group.category = 'store';
            group.method = input.value;
        }

        invalidateOfficialPreview();
        article.outerHTML = renderGroup(group, index);

        restoreShippingFields(
            sellerContainer.querySelector(
                `[data-seller-index="${index}"]`
            ),
            group
        );
        // 切換配送方式後，重新設定面交時間限制
        updateMeetingTimeMin();

        updateSummary();
        void refreshCheckoutEstimate();
    });


    // 只要配送表單內容改變，
    // 先前的正式試算金額立即失效。
    function onShippingFieldsEdited(event) {
        if (
            !event.target.closest(
                'form.checkout-seller-form'
            )
        ) {
            return;
        }

        invalidateOfficialPreview();
        updateSummary();
    }

    // 使用者輸入文字時
    sellerContainer.addEventListener(
        'input',
        onShippingFieldsEdited
    );

    // 使用者完成欄位變更時
    // 包含部分日期、選擇型欄位的情況
    sellerContainer.addEventListener(
        'change',
        onShippingFieldsEdited
    );

    updateSummary();
}

// ==========================================
// 10. 更新訂單金額
// ==========================================


function updateSummary() {

    const subtotal = sellers.reduce(
        (sum, group) =>
            sum + group.items.reduce(
                (itemSum, item) =>
                    itemSum + item.price * item.quantity,
                0
            ),
        0
    );

    // 示範模式使用前端運費。
    // 正式模式只要求選好配送方式。
    const ready =
        invalidCheckoutItemCount === 0 &&
        sellers.length > 0 &&
        sellers.every(group =>
            group.common.length > 0 &&
            group.method &&
            group.common.includes(group.method) &&
            (
                !isDemo ||
                Number.isFinite(
                    Number(group.fees[group.method])
                )
            )
        );

    const demoShipping = isDemo && ready
        ? sellers.reduce(
            (sum, group) =>
                sum + Number(group.fees[group.method]),
            0
        )
        : null;

    // 優先顯示正式預覽，否則使用即時試算結果
    const displayedPreview = !isDemo
        ? (officialPreview ?? estimatePreview)
        : null;

    const previewGroups = displayedPreview?.groups ?? null;

    // 根據即時試算狀態顯示適當的提示
    const estimateHint = !ready
        ? '請先選擇配送方式'
        : estimateStatus === 'error'
            ? '試算失敗，請重新整理'
            : '試算中…';

    summary.innerHTML = sellers.map(
        (group, index) => {

            const shippingLabel = !group.method
                ? group.category === 'store'
                    ? '請選擇超商品牌'
                    : '未選配送'
                : isDemo
                    ? `${METHODS[group.method]} ${
                        money(group.fees[group.method])
                    }`
                    : previewGroups
                        ? `${METHODS[group.method]} ${
                            money(previewGroups[index].shippingFee)
                        }`
                        : `${METHODS[group.method]} ${estimateHint}`;

            return `
                <div class="d-flex justify-content-between gap-2 mb-2 checkout-summary-line">
                    <span>
                        ${escapeHTML(group.name)}
                        （${group.items.length} 種商品）
                    </span>
                    <span>${shippingLabel}</span>
                </div>
            `;
        }
    ).join('');

    const subtotalElement = document.querySelector(
        '#checkout-subtotal'
    );

    const shippingElement = document.querySelector(
        '#checkout-shipping-fee'
    );

    const totalElement = document.querySelector(
        '#checkout-total'
    );

    if (isDemo) {

        subtotalElement.textContent = money(subtotal);

        shippingElement.textContent =
            demoShipping === null
                ? '尚未設定'
                : money(demoShipping);

        totalElement.textContent =
            demoShipping === null
                ? '—'
                : money(subtotal + demoShipping);

    } else if (displayedPreview) {

        const officialSubtotal =
            displayedPreview.groups.reduce(
                (sum, group) => sum + group.subtotal,
                0
            );

        const officialShipping =
            displayedPreview.groups.reduce(
                (sum, group) => sum + group.shippingFee,
                0
            );

        subtotalElement.textContent =
            money(officialSubtotal);

        shippingElement.textContent =
            money(officialShipping);

        totalElement.textContent =
            money(displayedPreview.totalAmount);

    
    } else {
        subtotalElement.textContent =  estimateHint;

        shippingElement.textContent = estimateHint;

        totalElement.textContent = estimateHint;
    }



    // 正式模式：同步更新各賣家卡片的小計
    if (!isDemo) {
        sellerContainer.querySelectorAll(
            '.checkout-seller-group'
        ).forEach(article => {

            const index = Number(
                article.dataset.sellerIndex
            );

            const subtotalElement =
                article.querySelector(
                    '[data-seller-subtotal]'
                );

            if (!subtotalElement) {
                return;
            }

            const previewGroup =
                displayedPreview?.groups?.[index];

            // 尚未試算或試算已失效時，
            // 不顯示舊金額。
            subtotalElement.textContent =
                previewGroup
                    ? money(previewGroup.subtotal)
                    : estimateHint;
        });
    }


    const hasPendingAttempt = !isDemo && hasUnconfirmedCheckout();
    // 同一個位置只顯示一個主要操作，避免誤按新的結帳。
    submit.hidden = hasPendingAttempt;
    recheckButton.hidden = !hasPendingAttempt || checkoutCompleted;

    submit.disabled =
        !ready ||
        submitting ||
        checkoutCompleted ||
        hasPendingAttempt;

}


/**
 * 即時金額試算。
 *
 * 只呼叫 /api/orders/estimate，
 * 不建立訂單、不修改庫存或購物車。
 */
async function refreshCheckoutEstimate() {
    if (isDemo || checkoutCompleted) {
        return;
    }

    // 每次重新試算都增加版本編號
    const revision = ++estimateRevision;
    // 重試時清除上一次即時試算的錯誤提示
    if (notice.textContent.startsWith('即時試算失敗：')) {
        showNotice(''); 
    }

    // 避免顯示上一種運送方式的舊金額
    estimatePreview = null;

    // 所有賣家都選好配送方式後才能試算
    const ready =
        invalidCheckoutItemCount === 0 &&
        sellers.length > 0 &&
        sellers.every(group =>
            group.method &&
            group.common.includes(group.method)
        );

    
    // 根據是否選好配送方式，設定目前狀態
    estimateStatus = ready ? 'loading' : 'idle';
    updateSummary();

    if (!ready) {
        return;
    }

    try {

        // 只需要商品、數量、配送方式
        // 不必填完地址、門市或面交時間
        const request = buildEstimateOrderRequest(
            sellers.map(group => ({
                items: group.items,
                shippingCode: group.method
            }))
        );

        const preview = await fetchCheckoutEstimate(
            request
        );

        // 如果使用者已經選了其他配送方式，
        // 舊請求的結果就不能再更新畫面。
        if (
            revision !== estimateRevision ||
            checkoutCompleted ||
            submitting
        ) {
            return;
        }

        // 確認後端回應對應目前的賣家與運送方式
        if (
            preview.groups.length !== sellers.length ||
            preview.groups.some((group, index) =>
                String(group.sellerId) !==
                    String(sellers[index].sellerId) ||
                group.shippingCode !==
                    sellers[index].method
            )
        ) {
            throw new Error(
                '後端試算結果與目前配送方式不一致'
            );
        }

        // 保存即時試算結果
        estimatePreview = preview;
        estimateStatus = 'success';

    } catch (error) {
        if (
            revision !== estimateRevision ||
            checkoutCompleted ||
            submitting
        ) {
            return;
        }

        estimateStatus = 'error';
        console.warn('即時試算失敗：', error);

        showNotice(
            `即時試算失敗：${error.message || '請稍後重試'}`,
            'warning'
        );

    } finally {
        if (
            revision === estimateRevision &&
            !checkoutCompleted &&
            !submitting
        ) {
            updateSummary();
        }
    }
}



// ==========================================
// 11. 驗證配送表單
// ==========================================

function validateShippingForms() {
    // 結帳前重新檢查現在的時間
    updateMeetingTimeMin();

    let firstInvalid = null;

    for (
        const form of
        sellerContainer.querySelectorAll(
            'form.checkout-seller-form'
        )
    ) {
        for (
            const input of
            form.querySelectorAll('input[required]')
        ) {
            if (
                !input.value.trim() ||
                !input.checkValidity()
            ) {
                input.classList.add('is-invalid');

                if (!firstInvalid) {
                    firstInvalid = input;
                }
            } else {
                input.classList.remove('is-invalid');
            }
        }
    }

    if (firstInvalid) {
        firstInvalid.focus();

        showNotice(
            '請先填妥所有賣家的必填配送資料。',
            'warning'
        );

        return false;
    }

    return true;
}

// ==========================================
// 12. 整理每位賣家的配送資料
// ==========================================

function collectCheckoutDrafts() {
    return sellers.map((group, index) => {
        const fields = {};

        const form = sellerContainer.querySelector(
            `[data-seller-index="${index}"] form.checkout-seller-form`
        );

        if (!form || !group.method) {
            throw new Error(
                '請先完成所有賣家的配送方式選擇'
            );
        }

        for (
            const input of
            form.querySelectorAll('[name]')
        ) {
            fields[input.name] = input.value.trim();
        }

        let destination = '';

        if (group.method === 'meet') {
            destination =
                `${fields.meetingPlace}；` +
                `${fields.meetingTime.replace('T', ' ')}`;

        } else if (
            group.method === 'seven' ||
            group.method === 'family'
        ) {
            destination =
                `${fields.storeName}` +
                `（店號 ${fields.storeCode}），` +
                fields.storeAddress;

        } else {
            destination =
                `${fields.postalCode} ${fields.address}`;
        }

        return {
            sellerId: group.sellerId,
            sellerName: group.name,
            items: group.items,

            shippingCode: group.method,
            shippingMethod: METHODS[group.method],
            shippingFee: Number(group.fees[group.method]),

            destination,
            recipient: fields.recipientName || '',
            phone: fields.phone || '',
            shippingInfo: fields
        };
    });
}

// ==========================================
// 13. 保存同一次正式結帳的 UUID
// ==========================================

function getOrCreateCheckoutAttempt(requestBody, buyerId) {
    const requestJson = JSON.stringify(requestBody);

    // 如果之前有尚未確認結果的結帳，
    // 必須沿用原本的 UUID 和請求內容。
    const previous = sessionStorage.getItem(
        CHECKOUT_ATTEMPT_KEY
    );

    if (previous) {
        let saved;

        try {
            saved = JSON.parse(previous);
        } catch {
            throw new Error(
                '先前的結帳紀錄無法讀取，請停止重試並先確認訂單是否已建立。'
            );
        }

        if (
            typeof saved?.requestKey !== 'string' ||
            typeof saved?.requestJson !== 'string'
        ) {
            throw new Error(
                '先前的結帳紀錄不完整，請先確認訂單狀態。'
            );
        }
        if (saved.buyerId !== buyerId) {
            throw new Error(
                '先前的結帳紀錄屬於其他帳號，' +
                '或缺少買家身分資訊。' +
                '請先確認原帳號的訂單結果，不要重新下單。'
            );
        }

        if (saved.requestJson !== requestJson) {
            throw new Error(
                '之前可能已有一筆結帳送出，' +
                '目前商品或配送內容不同。' +
                '請先確認該筆訂單的結果，不要直接建立新交易。'
            );
        }

        return saved.requestKey;
    }

    if (
        !globalThis.crypto ||
        typeof crypto.randomUUID !== 'function'
    ) {
        throw new Error(
            '目前環境無法產生安全的結帳識別碼，請使用 localhost 或 HTTPS。'
        );
    }

    const requestKey = crypto.randomUUID();

    // 在發送 HTTP 請求之前保存。
    // 如果儲存失敗，就不能發送正式訂單。
    sessionStorage.setItem(
        CHECKOUT_ATTEMPT_KEY,
        JSON.stringify({
            requestKey,
            requestJson,
            buyerId,
            startedAt: Date.now()
        })
    );

    return requestKey;
}

// ==========================================
// 14. 建立正式訂單
// ==========================================


/**
 * 建立正式訂單。
 *
 * 流程：
 * 1. 檢查正式下單是否開啟
 * 2. 整理後端請求資料
 * 3. 取得或沿用同一次結帳 UUID
 * 4. 呼叫後端建立訂單
 * 5. 驗證後端成功回傳
 * 6. 更新本次已購買商品的購物車數量
 * 7. 清理結帳暫存資料
 *
 * 注意：
 * 後端確認成功後，即使購物車清理失敗，
 * 也不能要求使用者重新下單。
 */
async function submitRealCheckout(drafts, confirmedRequest) {

    if (!ENABLE_REAL_CHECKOUT) {
        throw new Error(
            '正式下單目前尚未啟用。' +
            '本階段只完成前端整合，' +
            '沒有向後端建立訂單。'
        );
    }

    // 確認目前的商品與配送資料，
    // 仍然是買家剛剛看過的預覽內容。
    const currentRequest = buildCreateOrderRequest(drafts);

    if (
        !officialPreview ||
        JSON.stringify(currentRequest) !== officialPreviewRequestJson
    ) {
        throw new Error(
            '結帳資料已變更，請重新確認金額。'
        );
    }

    // 正式 POST 必須使用已包含確認價格的請求。
    // 不可以重新使用沒有價格欄位的舊請求。
    if (
        !confirmedRequest ||
        !Array.isArray(confirmedRequest.groups) ||
        confirmedRequest.groups.length !== currentRequest.groups.length
    ) {
        throw new Error(
            '缺少完整的買家確認價格，不能正式下單。'
        );
    }

    const requestBody = confirmedRequest;


        // 取得目前登入買家的 ID
        const memberResult = await api('/api/auth/me', {
            cache: 'no-store'
        });

        // 得標入口仍由後端逐筆驗證資格及停權時間。
        if (!auctionId && memberResult?.user?.tradingStatus === 'SUSPENDED') {
            throw new Error('交易停權中，無法發起新直購。既有訂單仍可處理。');
        }
        const buyerId = String(
            memberResult?.user?.id ?? ''
        ).trim();

        if (!/^[1-9]\d*$/.test(buyerId)) {
            throw new Error('無法確認目前登入的買家身分');
        }

    // 同一次結帳使用相同的 UUID，並綁定買家
    const requestKey =
        getOrCreateCheckoutAttempt(requestBody, buyerId);


    // 真正呼叫後端
    let createdOrders;
    try {
        createdOrders = await createOrder(requestBody, requestKey);
    } catch (error) {
        // 僅在伺服器確認已註銷這次提交時，才允許重新試算。
        if (error.cancelledRequestKey === requestKey) {
            const saved = JSON.parse(sessionStorage.getItem(CHECKOUT_ATTEMPT_KEY));
            if (saved?.requestKey === requestKey) {
                sessionStorage.removeItem(CHECKOUT_ATTEMPT_KEY);
                invalidateOfficialPreview();
                void refreshCheckoutEstimate();
            }
        }
        throw error;
    }

    // 後端回傳格式必須符合預期
    if (
        !Array.isArray(createdOrders) ||
        createdOrders.length !== drafts.length ||
        !createdOrders.every(order =>
            typeof order?.id === 'string' &&
            order.id.trim().length > 0
        )
    ) {
        throw new Error(
            '後端回應的訂單格式不完整，' +
            '請先確認訂單是否已建立，' +
            '不要重新發起新結帳。'
        );
    }

    // 到這裡，已收到後端成功回應。
    // 後續只是前端暫存資料的整理，
    // 不能再當成「訂單建立失敗」。

    // MongoDB 購物車已由訂單後端在 Transaction 中同步更新。
    // 前端不需要再次扣除商品數量。
    let cartWarning = '';

    // 已收到成功結果，無論購物車清理是否成功，
    // 都不再保留這次的待提交 UUID。
    try {
        if (!CHECKOUT_ATTEMPT_KEY.includes(':auction:')) sessionStorage.removeItem('checkoutSelection');
        sessionStorage.removeItem(CHECKOUT_ATTEMPT_KEY);
    } catch (error) {
        console.warn(
            '訂單已建立，但結帳暫存清理失敗：',
            error
        );

        cartWarning =
            '訂單已建立成功，但部分瀏覽器暫存未清理。' +
            '請勿重新下單，先確認購買訂單及購物車。';
    }

    return {
        orders: createdOrders,
        cartWarning
    };
}


/**
 * 發生結帳錯誤後，查詢先前的提交結果。
 * 回傳 true：已有結帳 UUID，已處理查詢結果。
 * 回傳 false：沒有可查詢的 UUID。
 */
async function checkPreviousSubmission() {

    lastSubmissionNotFound = false;
    let saved;

    try {
        saved = JSON.parse(
            sessionStorage.getItem(CHECKOUT_ATTEMPT_KEY) || 'null'
        );
    } catch {
        return false;
    }

    if (typeof saved?.requestKey !== 'string') {
        return false;
    }

    
    try {
        const memberResult = await api('/api/auth/me', {
            cache: 'no-store'
        });

        const buyerId = String(
            memberResult?.user?.id ?? ''
        ).trim();

        if (!saved.buyerId || saved.buyerId !== buyerId) {
            showNotice(
                '先前的結帳紀錄與目前登入帳號不符，' +
                '或是舊版未記錄買家身分。' +
                '請先使用原帳號確認購買訂單。',
                'danger'
            );

            return true;
        }

        const result = await fetchCheckoutSubmissionStatus(
            saved.requestKey
        );


        if (
            result?.status === 'completed' &&
            Array.isArray(result.orderIds) &&
            result.orderIds.length > 0
        ) {
            // 後端已確認訂單成立
            checkoutCompleted = true;

            try {
                if (!CHECKOUT_ATTEMPT_KEY.includes(':auction:')) sessionStorage.removeItem('checkoutSelection');
                sessionStorage.removeItem(CHECKOUT_ATTEMPT_KEY);
            } catch (error) {
                console.warn('結帳暫存清除失敗：', error);
            }

            showNotice(
                `已確認成功建立 ${result.orderIds.length} 筆訂單。`,
                'success'
            );

            window.location.assign(
                './selfPage.html?view=purchase'
            );

            return true;
        }
        // 僅當後端明確回報 cancelled 才清除舊 UUID。
        if (result?.status === 'cancelled') {
            sessionStorage.removeItem(CHECKOUT_ATTEMPT_KEY);
            showNotice('舊結帳已由後端確認註銷，可以重新結帳。', 'success');
            updateSummary();
            return true;
        }

        if (result?.status === 'pending' && await tryAutomaticAbandonment(saved)) {
            return true;
        }

        // pending 是可查詢、可安全放棄的狀態；processing 不可強制宣稱取消。
        showNotice(
            result?.status === 'pending'
                ? '上一筆結帳尚未完成，系統會自動確認並在安全時解除等待。'
                : '上一筆結帳仍在處理或結果未確認，請稍後重新查詢。',
            'warning'
        );

    } catch (error) {

        if (error.status === 404) {
            lastSubmissionNotFound = true;
            // 原 POST 尚未抵達伺服器時，後端取消 API 會建立永久註銷紀錄。
            if (await tryAutomaticAbandonment(saved)) return true;
            showNotice(
                '目前尚未找到這筆結帳紀錄，' +
                '不代表一定下單失敗。' +
                '請稍後確認購買訂單。',
                'warning'
            );
        } else {
            showNotice(
                '無法確認之前的結帳結果，' +
                '請先查看購買訂單，不要重複下單。',
                'warning'
            );
        }
    }

    // 有 UUID，但目前無法確認是否成功
    // 保留 UUID，避免建立另一筆新交易
    return true;
}


/**
 * 超過等待時間後，由系統向後端申請安全註銷。
 * 回應遺失、409、503、斷網都不清除 UUID；只有後端已確認 cancelled 才解除阻擋。
 */
async function tryAutomaticAbandonment(saved) {
    if (!ENABLE_UUID_ABANDONMENT || automaticRecoveryInFlight || !saved?.requestKey) {
        return false;
    }
    if (!Number.isFinite(saved.startedAt)) {
        // 舊版本缺少時間戳，從現在重新計時；避免對舊紀錄立即做取消。
        saved.startedAt = Date.now();
        sessionStorage.setItem(CHECKOUT_ATTEMPT_KEY, JSON.stringify(saved));
        return false;
    }
    if (Date.now() - saved.startedAt < UUID_AUTO_CANCEL_AFTER_MS) return false;

    automaticRecoveryInFlight = true;
    try {
        const result = await abandonCheckoutSubmission(saved.requestKey);
        if (result?.status !== 'cancelled') return false;
        const current = JSON.parse(sessionStorage.getItem(CHECKOUT_ATTEMPT_KEY) || 'null');
        if (current?.requestKey !== saved.requestKey ||
            String(current?.buyerId) !== String(saved.buyerId)) return false;
        sessionStorage.removeItem(CHECKOUT_ATTEMPT_KEY);
        invalidateOfficialPreview();
        showNotice('上一筆結帳已確認安全終止，可以重新結帳。', 'success');
        updateSummary();
        return true;
    } catch (error) {
        // 取消與下單競爭時的 409，以及斷網等情況，皆由下一輪再確認。
        return false;
    } finally {
        automaticRecoveryInFlight = false;
    }
}

recheckButton.addEventListener('click', async () => {

    if (recheckButton.disabled) {
        return;
    }

    recheckButton.disabled = true;

    // 記錄是否真的送出了 POST
    let attemptedPost = false;

    try {
        showNotice(
            '正在確認上一筆結帳結果...',
            'info'
        );

        // 第一次先查詢，不直接重送訂單
        const handled = await checkPreviousSubmission();

        if (!handled) {
            showNotice(
                '無法讀取先前的結帳紀錄，請先查看購買訂單。',
                'danger'
            );
            return;
        }

        // 已完成、processing、網路錯誤都不進行重試
        if (!lastSubmissionNotFound || checkoutCompleted) {
            return;
        }

        // 讀取原本保存的 UUID 與請求內容
        const saved = JSON.parse(
            sessionStorage.getItem(CHECKOUT_ATTEMPT_KEY) || 'null'
        );

        if (
            !saved ||
            typeof saved.requestKey !== 'string' ||
            typeof saved.requestJson !== 'string'
        ) {
            throw new Error('原本的結帳紀錄不完整，不能重試。');
        }

        // 必須與第一次結帳的買家相同
        const member = await api('/api/auth/me', {
            cache: 'no-store'
        });

        const buyerId = String(member?.user?.id ?? '').trim();

        if (
            !/^[1-9]\d*$/.test(buyerId) ||
            saved.buyerId !== buyerId
        ) {
            throw new Error(
                '目前登入帳號與原本結帳的買家不同，禁止重試。'
            );
        }

        // 必須使用當初保存的原始訂單內容
        const originalRequest = JSON.parse(saved.requestJson);

        if (
            !originalRequest ||
            !Array.isArray(originalRequest.groups) ||
            originalRequest.groups.length === 0
        ) {
            throw new Error('原本的訂單資料不完整。');
        }

        // 舊版 UUID 可能沒有保存確認價格。
        // 這種請求不能直接重試，
        // 但也不能擅自清除 UUID。
        const hasConfirmedPrices =
            originalRequest.groups.every(group =>
                Number.isSafeInteger(group.confirmedShippingFee) &&
                group.confirmedShippingFee >= 0 &&
                Array.isArray(group.items) &&
                group.items.every(item =>
                    Number.isSafeInteger(item.confirmedUnitPrice) &&
                    item.confirmedUnitPrice >= 0
                )
            );

        if (!hasConfirmedPrices) {
            throw new Error(
                '先前的結帳紀錄沒有保存完整的確認價格。' +
                '目前不能直接重送，請先確認原訂單狀態。'
            );
        }

        // 重新取得最新金額，不能直接沿用舊價格
        const preview = await fetchCheckoutPreview(
            originalRequest
        );

        if (
            !Number.isSafeInteger(preview?.totalAmount) ||
            !Array.isArray(preview?.groups) ||
            preview.groups.length !== originalRequest.groups.length
        ) {
            throw new Error('無法確認重試訂單的最新金額。');
        }

        // 比較原本確認的每件商品單價與運費
        // 總額相同但價格組成不同，也不得重試
        assertConfirmedPricesUnchanged(
            originalRequest,
            preview
        );

        // 買家必須再次確認金額
        const confirmed = window.confirm(
            '目前查不到上一筆結帳紀錄。\n\n' +
            '是否使用原本的 UUID 與相同訂單資料重試？\n\n' +
            `最新應付總額：${money(preview.totalAmount)}\n\n` +
            '系統不會建立新的結帳識別碼，' +
            '後端仍會檢查重複提交與庫存。'
        );

        if (!confirmed) {
            showNotice(
                '已取消重試，原本的結帳紀錄仍保留。',
                'info'
            );
            return;
        }

        // 真正重試：原 UUID + 原請求，不產生新的結帳
        attemptedPost = true;

        const orders = await createOrder(
            originalRequest,
            saved.requestKey
        );

        if (
            !Array.isArray(orders) ||
            orders.length !== originalRequest.groups.length ||
            !orders.every(order =>
                typeof order?.id === 'string' &&
                order.id.trim().length > 0
            )
        ) {
            // 回應異常，先查後端狀態，不自行認定成功
            await checkPreviousSubmission();
            return;
        }

        // 後端已回傳有效的建立成功結果
        checkoutCompleted = true;

        try {
            if (!CHECKOUT_ATTEMPT_KEY.includes(':auction:')) sessionStorage.removeItem('checkoutSelection');
            sessionStorage.removeItem(CHECKOUT_ATTEMPT_KEY);
        } catch (error) {
            console.warn('訂單成功，但暫存清理失敗：', error);
            showNotice(
                '訂單已成功，但瀏覽器暫存未清理。' +
                '請勿再次下單，先查看購買訂單。',
                'warning'
            );
            return;
        }

        window.location.assign(
            './selfPage.html?view=purchase'
        );

    } catch (error) {
        console.error('結帳重試處理：', error);

        if (attemptedPost) {
            // POST 可能已經成功，不能直接認定失敗
            await checkPreviousSubmission();

            if (!checkoutCompleted) {
                showNotice(
                    '重試請求可能已送達後端，' +
                    '但目前尚未確認結果。' +
                    '請重新查詢，不要建立新的結帳。',
                    'warning'
                );
            }
        } else {
            showNotice(
                error.message || '無法安全重試結帳。',
                'danger'
            );
        }

    } finally {
        recheckButton.disabled = false;
        updateSummary();
    }
});


// ==========================================
// 15. 點擊確認結帳
// ==========================================


submit.addEventListener('click', async () => {

    if (
        submitting ||
        checkoutCompleted ||
        !validateShippingForms()
    ) {
        return;
    }

    showNotice('');

    submitting = true;
    submit.disabled = true;
    confirmButton.disabled = true;

    try {

        let preview = null;

        // 正式模式向後端取得最新試算
        if (!isDemo) {

            invalidateOfficialPreview();

            const requestVersion = checkoutDataVersion;

            const drafts = collectCheckoutDrafts();

            const request =
                buildCreateOrderRequest(drafts);

            const requestJson =
                JSON.stringify(request);

            preview = await fetchCheckoutPreview(
                request
            );

            // 如果等待後端回應期間，使用者修改過配送資料，
            // 就拒絕這次已經過期的預覽結果。
            if (requestVersion !== checkoutDataVersion) {
                throw new Error(
                    '結帳資料在試算期間已修改，請重新確認金額。'
                );
            }

            // 確認後端回傳的群組和畫面一致
            if (
                preview.groups.length !== sellers.length ||
                preview.groups.some(
                    (group, index) =>
                        String(group.sellerId) !==
                            String(sellers[index].sellerId) ||
                        group.shippingCode !==
                            sellers[index].method
                )
            ) {
                throw new Error(
                    '後端預覽與結帳商品群組不一致，請重新整理商品資料。'
                );
            }

            // 避免等待 API 的過程中資料被修改
            const currentRequest =
                buildCreateOrderRequest(
                    collectCheckoutDrafts()
                );

            if (
                JSON.stringify(currentRequest) !== requestJson
            ) {
                throw new Error(
                    '配送資料已改變，請重新試算。'
                );
            }

            officialPreview = preview;
            officialPreviewRequestJson = requestJson;
        }

        const total = isDemo
            ? document.querySelector(
                '#checkout-total'
            ).textContent
            : money(preview.totalAmount);

        const description = isDemo
            ? '本次只會建立前端示範訂單，不修改後端資料。'
            : '這是目前的試算價格，正式下單時後端仍會重新驗證。';

        
        // 確認正式預覽包含每件商品的最新單價。
        // 若資料不完整，不允許顯示可確認下單的視窗。
        if (!isDemo) {
            buildConfirmedCreateOrderRequest(
                buildCreateOrderRequest(
                    collectCheckoutDrafts()
                ),
                preview
            );
        }

        const shippingDetails = collectCheckoutDrafts().map(draft => {
            const lines = deliverySummary(draft).map(escapeHTML);
            return `<div class="rounded-3 bg-light p-2 mb-2 text-break">
                <strong>配送方式：${lines[0]}</strong>
                ${lines.slice(1).map(text => `<div>${text}</div>`).join('')}
            </div>`;
        });

        // 顯示後端正式預覽中的商品明細
        const officialItemDetails = isDemo
            ? ''
            : preview.groups.map((group, groupIndex) => {
                const sellerName = escapeHTML(
                    sellers[groupIndex].name
                );

                const itemLines = group.items.map(item => {
                    const matchingItem = sellers[
                        groupIndex
                    ].items.find(
                        product =>
                            String(product.productId ?? product.id) ===
                            String(item.productId)
                    );

                    const productName = matchingItem?.name ??
                        item.productId;

                    return `
                        <li>
                            ${escapeHTML(String(productName))}
                            ：${money(item.unitPrice)}
                            × ${item.quantity}
                            ＝ ${money(
                                item.unitPrice * item.quantity
                            )}
                        </li>
                    `;
                }).join('');

                return `
                    <div class="mb-3">
                        <strong>${sellerName}</strong>
                        ${shippingDetails[groupIndex]}
                        <ul class="mb-1">
                            ${itemLines}
                        </ul>
                        <p class="mb-1">
                            商品小計：
                            ${money(group.subtotal)}
                        </p>
                        <p class="mb-1">
                            運費：
                            ${money(group.shippingFee)}
                        </p>
                        <p class="fw-semibold">
                            本賣家合計：
                            ${money(group.totalAmount)}
                        </p>
                    </div>
                `;
            }).join('');

        document.querySelector(
            '#checkout-confirm-details'
        ).innerHTML = `
            <p>
                本次將向
                <strong>${sellers.length}</strong>
                位賣家購買商品。
            </p>

            ${isDemo ? `
                <ul>
                    ${sellers.map((group, index) => `
                        <li>
                            ${escapeHTML(group.name)}：
                            運費 ${money(group.fees[group.method])}
                            ${shippingDetails[index]}
                        </li>
                    `).join('')}
                </ul>
            ` : officialItemDetails}
            <p class="fw-bold">
                ${isDemo ? '前端示範' : '後端正式試算'}
                應付總額：${total}
            </p>

            <p class="small text-muted">
                ${description}
            </p>

            ${
                !isDemo && !ENABLE_REAL_CHECKOUT
                    ? `
                        <p class="text-warning fw-semibold">
                            正式下單尚未啟用，
                            本次僅可查看後端試算。
                        </p>
                    `
                    : ''
            }
        `;

        updateSummary();

        // 正式下單尚未啟用，禁止確認送出
        confirmButton.disabled =
            !isDemo && !ENABLE_REAL_CHECKOUT;

        bootstrap.Modal.getOrCreateInstance(
            document.querySelector(
                '#checkoutConfirmModal'
            )
        ).show();

    } catch (error) {

        invalidateOfficialPreview();

        showNotice(
            error.message || '無法取得後端結帳預覽',
            'danger'
        );

        window.scrollTo({
            top: 0,
            behavior: 'smooth'
        });

    } finally {

        submitting = false;

        updateSummary();
    }
});


// ==========================================
// 16. 二次確認後建立訂單
// ==========================================

confirmButton.addEventListener('click', async () => {
    if (
        submitting ||
        checkoutCompleted ||
        (!isDemo && hasUnconfirmedCheckout()) ||
        (!isDemo && !ENABLE_REAL_CHECKOUT)
    ) {
        return;
    }

    if (!validateShippingForms()) {
        return;
    }

    submitting = true;
    confirmButton.disabled = true;
    submit.disabled = true;

    try {
        const drafts = collectCheckoutDrafts();

        // 示範模式完全沿用原本的前端流程
        if (isDemo) {
            const created = createPreviewOrders(
                drafts,
                { updateCart: false }
            );

            sessionStorage.removeItem(
                'checkoutSelection'
            );

            bootstrap.Modal.getOrCreateInstance(
                document.querySelector('#checkoutConfirmModal')
            ).hide();

            showNotice(
                `已建立 ${created.length} 筆前端測試訂單；` +
                '範例模式不修改購物車，也不通知其他會員。',
                'success'
            );

            window.location.assign(
                './selfPage.html?demo=1&view=purchase'
            );

            return;
        }

        // 確認表單和試算時的內容完全一致
        const request = buildCreateOrderRequest(drafts);

        if (
            !officialPreview ||
            JSON.stringify(request) !== officialPreviewRequestJson
        ) {
            throw new Error(
                '結帳資料已變更，請重新試算金額。'
            );
        }

        if (!ENABLE_REAL_CHECKOUT) {
            throw new Error(
                '正式下單尚未啟用，本階段只提供後端試算。'
            );
        }

        // 先鎖定買家在確認視窗看過的商品單價與運費。
        const confirmedRequest = buildConfirmedCreateOrderRequest(
            request,
            officialPreview
        );

        // 正式建立訂單只呼叫一次
        const result = await submitRealCheckout(
            drafts,
            confirmedRequest
        );

        // 後端已確認成功，不允許再次提交
        checkoutCompleted = true;

        bootstrap.Modal.getOrCreateInstance(
            document.querySelector('#checkoutConfirmModal')
        ).hide();

        if (result.cartWarning) {
            // 若購物車整理失敗，留在頁面顯示警告，
            // 避免重新導向後使用者看不到訊息。
            showNotice(
                result.cartWarning,
                'warning'
            );

            window.scrollTo({
                top: 0,
                behavior: 'smooth'
            });

        } else {
            showNotice(
                `已成功建立 ${result.orders.length} 筆正式訂單。`,
                'success'
            );

            window.location.assign(
                './selfPage.html?view=purchase'
            );
        }

    } catch (error) {
        console.error(
            '結帳處理未完成：',
            error
        );

        bootstrap.Modal.getOrCreateInstance(
            document.querySelector('#checkoutConfirmModal')
        ).hide();

        
    // 正式模式若已有結帳 UUID，先查詢提交結果
    const handled = !isDemo &&
        await checkPreviousSubmission();

    // 沒有結帳 UUID，代表目前沒有可查詢的提交紀錄
    if (!handled) {
        showNotice(
            error.message || '結帳處理未完成',
            'danger'
        );
    }


        window.scrollTo({
            top: 0,
            behavior: 'smooth'
        });

    } finally {
        submitting = false;

        // 正式模式必須已取得有效預覽，
        // 並且正式下單功能已啟用，才可確認。
        confirmButton.disabled =
            checkoutCompleted ||
            (!isDemo && hasUnconfirmedCheckout()) ||
            (
                !isDemo &&
                (
                    !ENABLE_REAL_CHECKOUT ||
                    !officialPreview
                )
            );

        updateSummary();
    }
});

// ==========================================
// 17. 初始化畫面
// ==========================================


async function initializeCheckout() {

    // 重新進入頁面時，先檢查上一筆結帳
    if (!isDemo && hasUnconfirmedCheckout()) {

        showNotice(
            '偵測到之前尚未確認的結帳，正在查詢訂單結果...',
            'info'
        );

        const handled = await checkPreviousSubmission();

        // 已確認成功，checkPreviousSubmission 會導向購買訂單
        if (checkoutCompleted) {
            return;
        }

        if (!handled) {
            showNotice(
                '無法安全讀取先前的結帳紀錄，' +
                '請先確認購買訂單，不要重新下單。',
                'danger'
            );
        }
    }


    // 示範模式維持原本流程
    if (isDemo || sellers.length === 0) {
        renderSellers();
        void refreshCheckoutEstimate();
        return;
    }

    renderListSkeleton(
        sellerContainer,
        Math.max(1, sellers.length),
        { label: '正在確認各賣家的運費設定…' }
    );

    try {
        // 每位賣家分別取得自己的運費
        const feeMaps = await Promise.all(
            sellers.map(group =>
                api(
                    `/api/shipping-settings/sellers/${encodeURIComponent(group.sellerId)}`,
                    { cache: 'no-store' }
                )
            )
        );

        sellers.forEach((group, index) => {
            const fees = feeMaps[index];

            if (
                !fees ||
                typeof fees !== 'object' ||
                Array.isArray(fees)
            ) {
                throw new Error('後端運費資料格式不正確');
            }

            group.fees = fees;

            // 保留商品支援，而且賣家確實設定運費的方法
            group.common = group.common.filter(method =>
                Number.isSafeInteger(fees[method]) &&
                fees[method] >= 0
            );

            // 原本預選的方式若不可用，重新選擇
            if (!group.common.includes(group.method)) {
                group.category = group.common.includes('meet')
                    ? 'meet'
                    : group.common.some(method =>
                        method === 'seven' || method === 'family'
                    )
                        ? 'store'
                        : group.common.includes('post')
                            ? 'post'
                            : '';

                group.method =
                    group.category === 'store'
                        ? ''
                        : group.category;
            }
        });

    } catch (error) {

        // API 查詢失敗時，禁止繼續結帳
        // 避免使用不確定的運費
        sellers.forEach(group => {
            group.common = [];
            group.category = '';
            group.method = '';
        });

        showNotice(
            `無法確認賣家運費設定：${error.message || '請重新整理頁面'}`,
            'danger'
        );
    }

    renderSellers();

    if (!hasUnconfirmedCheckout()) {
        void refreshCheckoutEstimate();
    }
}

void initializeCheckout();


// 頁面保持開啟時也會自動核對，不只依賴使用者按「重新查詢」。
// 需同時開啟後端 checkout.abandonment.enabled，才能執行安全註銷。
if (ENABLE_UUID_ABANDONMENT) {
    setInterval(() => {
        if (!isDemo && !checkoutCompleted && !submitting && hasUnconfirmedCheckout()) {
            void checkPreviousSubmission();
        }
    }, UUID_RECHECK_INTERVAL_MS);

    window.addEventListener('online', () => {
        if (!isDemo && !checkoutCompleted && hasUnconfirmedCheckout()) {
            void checkPreviousSubmission();
        }
    });
}
