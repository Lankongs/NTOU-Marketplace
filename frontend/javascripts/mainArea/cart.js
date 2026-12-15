
/**
 * 購物車頁面互動
 * 正式模式使用 Spring Boot 購物車 API。
 * ?demo=1 保留原本的前端示範功能。
 */

import { itemKey } from './cartStore.js';
import { api } from '../auth/api.js';
import {
  updateCartItemQuantity,
  deleteCartItem
} from './cartApi.js';

// ==========================================
// 1. 頁面設定與示範商品
// ==========================================

const DEMO = new URLSearchParams(location.search).get('demo') === '1';

const $ = (id) => document.getElementById(id);

const money = (value) =>
  'NT$ ' + Math.max(0, Number(value) || 0).toLocaleString('zh-TW');

// 購物車顯示的配送方式名稱
const SHIPPING_LABELS = {
  meet: '校內面交',
  seven: '7-ELEVEN',
  family: '全家',
  post: '郵寄'
};

// 示範模式使用的商品資料
const demoProducts = [
  {
    id: 'demo1',
    type: 'direct',
    name: '計算機 Casio fx-991EX',
    price: 450,
    quantity: 5,
    image: '',
    sellerId: 'a',
    sellerName: '海大二手小舖',
    status: 'selling',
    shipping: '校內面交'
  },
  {
    id: 'demo2',
    type: 'direct',
    name: '資料結構與演算法原文書',
    price: 280,
    quantity: 3,
    image: '',
    sellerId: 'a',
    sellerName: '海大二手小舖',
    status: 'selling',
    shipping: '校內面交'
  },
  {
    id: 'demo3',
    type: 'direct',
    name: '無線藍牙滑鼠',
    price: 320,
    quantity: 8,
    image: '',
    sellerId: 'b',
    sellerName: '基隆生活選物',
    status: 'selling',
    shipping: '超商取貨'
  },
  {
    id: 'demo4',
    type: 'direct',
    name: '校園紀念帆布袋',
    price: 180,
    quantity: 0,
    image: '',
    sellerId: 'b',
    sellerName: '基隆生活選物',
    status: 'sold',
    shipping: '校內面交'
  }
];

// 建立示範模式的購物車商品
function defaultDemoItems() {
  return [
    { productId: 'demo1', variant: 'default', qty: 1 },
    { productId: 'demo2', variant: 'default', qty: 2 },
    { productId: 'demo3', variant: 'default', qty: 1 },
    { productId: 'demo4', variant: 'default', qty: 1 }
  ];
}

let demoItems = defaultDemoItems();

// 使用者目前勾選的商品
let selected = new Set();

// 目前購物車中的商品項目
let currentItems = [];

// 商品詳細資料
let currentProducts = new Map();

// 防止重複送出修改請求
let cartBusy = false;


// ==========================================
// 2. 提示訊息與商品資料
// ==========================================

// 顯示購物車提示或錯誤訊息

function notice(message, warning = false) {
    const node = $('cart-notice');

    node.replaceChildren();
    node.classList.toggle('warning', warning);
    node.hidden = !message;

    if (!message) {
        return;
    }

    // 通知文字
    const text = document.createElement('span');
    text.textContent = message;

    // 關閉通知按鈕
    const closeButton = document.createElement('button');
    closeButton.type = 'button';
    closeButton.className = 'btn-close ms-3';
    closeButton.setAttribute('aria-label', '關閉通知');

    closeButton.addEventListener('click', () => {
        notice('');
    });

    node.append(text, closeButton);
}


// 從後端取得完整的購物車資料
async function loadCartFromBackend() {

  const cart = await api('/api/cart/details', {
    cache: 'no-store'
  });

  if (!cart || !Array.isArray(cart.items)) {
    throw new Error('後端回傳的購物車資料格式不正確');
  }

  // 將後端商品數量轉成原本 cart.js 使用的 qty
  currentItems = cart.items.map((item) => ({
    productId: String(item.productId),
    variant: item.variant || 'default',
    qty: Number(item.quantity) || 0
  }));

  // 建立商品 ID 與完整商品資訊的對應
  currentProducts = new Map(
    cart.items.map((item) => [
      String(item.productId),
      {
        id: String(item.productId),
        name: item.name,
        image: item.image,
        price: item.price,
        quantity: item.stock,
        type: item.type,
        status: item.status,
        sellerId: item.sellerId,
        sellerName: item.sellerName,
        shipping: item.shipping,
        available: item.available,
        reason: item.reason
      }
    ])
  );
}


/**
 * 根據最新庫存，自動調整購物車數量。
 * 只處理仍在販售、庫存大於 0 的商品。
 */
async function autoAdjustCartQuantities() {

    if (DEMO) return;

    const adjusted = [];
    const failed = [];

    for (const item of currentItems) {

        const product = currentProducts.get(
            String(item.productId)
        );

        const stock = Number(product?.quantity);

        // 商品下架、售完或其他不可購買狀態，不自動修改
        if (
            product?.available !== true ||
            !Number.isInteger(stock) ||
            stock <= 0
        ) {
            continue;
        }

        // 數量正常，不需要調整
        if (
            !Number.isInteger(item.qty) ||
            item.qty <= stock
        ) {
            continue;
        }

        const oldQuantity = item.qty;

        try {

            // 將購物車數量更新到 MongoDB
            await updateCartItemQuantity(
                item.productId,
                stock
            );

            // 數量已改變，取消該商品的勾選
            selected.delete(
                itemKey(item.productId, item.variant)
            );

            adjusted.push(
                `「${product.name}」已由 ${oldQuantity} 件調整為 ${stock} 件`
            );

        } catch (error) {

            console.error(
                "自動調整購物車數量失敗：",
                error
            );

            failed.push(product.name || item.productId);
        }
    }

    // 沒有異動就不顯示任何通知
    if (adjusted.length === 0 && failed.length === 0) {
        return;
    }

    // 重新取得後端最新購物車資料
    await loadCartFromBackend();

    // 顯示一次性的調整通知
    if (adjusted.length > 0 && failed.length === 0) {

        notice(
            "購物車庫存已更新：" +
            adjusted.join("；") +
            "。請確認購買數量後再結帳。",
            true
        );

    } else {

        const messages = [];

        if (adjusted.length > 0) {
            messages.push(adjusted.join("；"));
        }

        if (failed.length > 0) {
            messages.push(
                "以下商品無法自動調整，請稍後重試：" +
                failed.join("、")
            );
        }

        notice(messages.join("。"), true);
    }
}


// 示範模式使用本地測試商品
function currentView() {
  if (DEMO) {
    currentItems = demoItems;

    currentProducts = new Map(
      demoProducts.map((product) => [
        product.id,
        product
      ])
    );
  }
}

// 整理一筆商品顯示需要的資料
function details(item) {

  const product = currentProducts.get(
    String(item.productId)
  );

  const snapshot = item.snapshot || {};

  const sellerName =
    product?.sellerName ||
    product?.seller?.name ||
    snapshot.sellerName ||
    '賣家資訊待補';

  const sellerId = String(
    product?.sellerId ??
    product?.seller?.id ??
    snapshot.sellerId ??
    'unknown'
  );

  const stock = product
    ? Math.max(0, Math.floor(Number(product.quantity) || 0))
    : 0;

  // 正式模式採用後端提供的 available
  // 並確認購物車數量沒有超過庫存
  const active = DEMO
    ? Boolean(
        product &&
        product.type === 'direct' &&
        product.status !== 'delisted' &&
        product.status !== 'sold' &&
        product.sellerStatus !== 'suspended' &&
        stock > 0
      )
    : Boolean(
        product?.available &&
        item.qty > 0 &&
        item.qty <= stock
      );

  let reason = product?.reason || '';

  if (!reason && !product) {
    reason = '商品資訊已失效';
  } else if (!reason && item.qty > stock) {
    reason = '購物車數量超過目前庫存';
  } else if (!reason && product?.type !== 'direct') {
    reason = '非直購商品';
  } else if (!reason && product?.sellerStatus === 'suspended') {
    reason = '賣家已停權';
  } else if (!reason && product?.status === 'delisted') {
    reason = '商品已下架';
  } else if (
    !reason &&
    (product?.status === 'sold' || stock <= 0)
  ) {
    reason = '商品已售完';
  }

  return {
    item,
    name: product?.name || snapshot.name || '未知商品',
    image: product?.image || snapshot.image || '',
    price: Number(product?.price ?? snapshot.price ?? 0),
    sellerName,
    sellerId,
    stock,
    shippingMethods: checkoutMethods(product || snapshot),
    active,
    reason,
    key: itemKey(item.productId, item.variant)
  };
}


// ==========================================
// 3. 建立 HTML 元素
// ==========================================

// 建立指定標籤與 CSS 類別的元素
function el(tag, className = '', content = '') {

  const node = document.createElement(tag);

  if (className) {
    node.className = className;
  }

  if (content) {
    node.textContent = content;
  }

  return node;
}

// 建立勾選框
function labelCheckbox(
  checked,
  disabled = false,
  ariaLabel = ''
) {

  const checkbox = document.createElement('input');

  checkbox.type = 'checkbox';
  checkbox.checked = checked;
  checkbox.disabled = disabled;

  checkbox.setAttribute('aria-label', ariaLabel);

  return checkbox;
}


// ==========================================
// 4. 建立單筆購物車商品畫面
// ==========================================

function itemNode(data) {

  // 點擊圖片或名稱時，前往商品詳細頁面
  const productId = String(data.item.productId ?? '').trim();

  const canOpenProduct =
      !DEMO &&
      productId !== '' &&
      data.name !== '未知商品';

  const openProductDetail = () => {
      if (!canOpenProduct) return;

      window.location.assign(
          `./cardInfo.html?id=${encodeURIComponent(productId)}`
      );
  };

  const row = el(
    'article',
    'cart-item' + (data.active ? '' : ' invalid')
  );

  // ------------------------------
  // 商品勾選框
  // ------------------------------

  const checkbox = labelCheckbox(
    selected.has(data.key),
    cartBusy || !data.active,
    '選取' + data.name
  );

  checkbox.addEventListener('change', () => {

    if (checkbox.checked) {
      selected.add(data.key);
    } else {
      selected.delete(data.key);
    }

    render();
  });

  row.append(checkbox);

  // ------------------------------
  // 商品圖片
  // ------------------------------

  const photo = el(
      canOpenProduct ? 'button' : 'div',
      'cart-item-image' + (canOpenProduct ? ' cart-product-link' : '')
  );

  if (canOpenProduct) {
      photo.type = 'button';
      photo.setAttribute('aria-label', `查看商品：${data.name}`);
      photo.addEventListener('click', openProductDetail);
  }

  if (
    data.image &&
    /^(data:image\/|https?:\/|\/|\.\/)/i.test(data.image)
  ) {

    const image = document.createElement('img');

    image.src = data.image;
    image.alt = data.name;

    image.onerror = () => {
      photo.textContent = '📦';
    };

    photo.append(image);

  } else {
    photo.textContent = '📦';
  }

  row.append(photo);

  // ------------------------------
  // 商品名稱、規格與價格
  // ------------------------------

  const main = el('div', 'cart-item-main');

  const nameTitle = el('h3', 'cart-item-name');

  if (canOpenProduct) {
      const nameButton = el(
          'button',
          'cart-product-name-link',
          data.name
      );

      nameButton.type = 'button';
      nameButton.addEventListener('click', openProductDetail);

      nameTitle.append(nameButton);
  } else {
      nameTitle.textContent = data.name;
  }

  main.append(nameTitle);
  // 只有商品真的有規格時才顯示
  const variant = String(data.item.variant ?? '').trim();
  if (
    variant &&
    variant.toLowerCase() !== 'default' &&
    variant !== '預設規格'
  ) {
    main.append(
      el('div', 'cart-item-meta', `規格：${variant}`)
    );
  }

  // ------------------------------
  // 商品支援的運送方式
  // ------------------------------

  const shippingInfo = el(
    'div',
    'cart-item-shipping'
  );

  shippingInfo.append(
    el('span', 'cart-shipping-label', '支援配送：')
  );

  if (data.shippingMethods.length > 0) {

    // 每個運送方式各自顯示成標籤
    data.shippingMethods.forEach((method) => {

      shippingInfo.append(
        el(
          'span',
          'cart-shipping-method',
          SHIPPING_LABELS[method]
        )
      );

    });

  } else {

    // 商品沒有提供可辨識的運送方式
    shippingInfo.append(
      el(
        'span',
        'cart-shipping-empty',
        '未提供配送資訊'
      )
    );

  }

  main.append(shippingInfo);


  main.append(
    el('div', 'cart-item-price', money(data.price))
  );

  // 商品無法購買時顯示原因
  if (!data.active) {
    main.append(
      el('div', 'cart-item-status', data.reason)
    );
  }

  row.append(main);

  // ------------------------------
  // 商品數量操作區
  // ------------------------------

  const actions = el('div', 'cart-item-actions');
  const quantity = el('div', 'cart-qty');

  // 減少數量
  const minus = el('button', '', '−');

  minus.type = 'button';
  minus.disabled =
    cartBusy ||
    !data.active ||
    data.item.qty <= 1;

  minus.setAttribute(
    'aria-label',
    '減少 ' + data.name
  );

  minus.addEventListener('click', () => {
    editQty(data, data.item.qty - 1);
  });

  // 數量輸入框
  const input = document.createElement('input');

  input.type = 'number';
  input.min = '0';
  input.max = String(data.stock);
  input.step = '1';
  input.value = data.item.qty;

  input.disabled = cartBusy || !data.active;

  input.setAttribute(
    'aria-label',
    data.name + ' 數量'
  );

  input.addEventListener('change', () => {
    editQty(data, input.value);
  });

  // 增加數量
  const plus = el('button', '', '+');

  plus.type = 'button';

  plus.disabled =
    cartBusy ||
    !data.active ||
    data.item.qty >= data.stock;

  plus.setAttribute(
    'aria-label',
    '增加 ' + data.name
  );

  plus.addEventListener('click', () => {
    editQty(data, data.item.qty + 1);
  });

  quantity.append(minus, input, plus);

  // ------------------------------
  // 刪除商品
  // ------------------------------

  const deleteButton = el(
    'button',
    'cart-delete',
    '⌫ 刪除'
  );

  deleteButton.type = 'button';
  deleteButton.disabled = cartBusy;

  deleteButton.addEventListener('click', () => {

    runCartMutation(async () => {

      await remove(data);

      selected.delete(data.key);

      notice('已將商品從購物車移除');
    });
  });

  actions.append(quantity, deleteButton);
  row.append(actions);

  return row;
}


// ==========================================
// 5. 修改商品數量與刪除商品
// ==========================================

// 執行購物車修改操作
async function runCartMutation(action) {

  // 防止同時送出多個請求
  if (cartBusy) {
    return;
  }

  cartBusy = true;
  render();

  try {

    await action();

    // 正式模式：修改完成後重新讀取後端資料
    if (!DEMO) {
      await loadCartFromBackend();
    }

  } catch (error) {

    console.error('購物車操作失敗：', error);

    notice(
      error.message || '購物車操作失敗，請稍後再試。',
      true
    );

  } finally {

    cartBusy = false;
    render();
  }
}

// 刪除指定商品
async function remove(data) {

  if (DEMO) {

    demoItems = demoItems.filter(
      (item) =>
        itemKey(item.productId, item.variant) !== data.key
    );

  } else {

    // 正式模式：呼叫 DELETE API
    await deleteCartItem(data.item.productId);
  }
}

// 修改商品數量
function editQty(data, rawValue) {

  const value = Number(rawValue);

  // 檢查數量是否為合法整數
  if (
    rawValue === '' ||
    !Number.isInteger(value) ||
    value < 0
  ) {

    notice('數量必須是 0 到庫存上限的整數', true);
    render();
    return;
  }

  // 避免超過商品庫存
  const quantity = Math.min(value, data.stock);

  if (value > data.stock) {
    notice(
      '僅剩 ' + data.stock + ' 件，已調整數量',
      true
    );
  }

  runCartMutation(async () => {

    // 數量為 0 時刪除商品
    if (quantity === 0) {

      await remove(data);

      selected.delete(data.key);

      notice('已將商品從購物車移除');

    } else if (DEMO) {

      // 示範模式：修改本地資料
      data.item.qty = quantity;

    } else {

      // 正式模式：呼叫 PUT API
      await updateCartItemQuantity(
        data.item.productId,
        quantity
      );
    }
  });
}


// ==========================================
// 6. 購物車畫面渲染
// ==========================================

function render() {

  currentView();

  // 整理所有商品的顯示資料
  const all = currentItems.map(details);

  // 只保留可購買商品的勾選狀態
  const validKeys = new Set(
    all
      .filter((data) => data.active)
      .map((data) => data.key)
  );

  selected = new Set(
    [...selected].filter(
      (key) => validKeys.has(key)
    )
  );

  // ------------------------------
  // 商品數量與空購物車提示
  // ------------------------------

  $('cart-item-count').textContent =
    all.length + ' 件商品';

  $('cart-empty').hidden = all.length > 0;

  $('cart-list-toolbar').hidden = all.length === 0;

  // ------------------------------
  // 依賣家分組
  // ------------------------------

  const grouped = new Map();

  for (const data of all) {

    const groupKey =
      data.sellerId + '|' + data.sellerName;

    if (!grouped.has(groupKey)) {

      grouped.set(groupKey, {
        name: data.sellerName,
        items: []
      });
    }

    grouped.get(groupKey).items.push(data);
  }

  const groups = [...grouped.values()].sort(
    (a, b) =>
      a.name.localeCompare(b.name, 'zh-Hant')
  );

  // 購物車商品顯示位置
  const container = $('cart-seller-groups');

  container.replaceChildren();

  $('cart-seller-summary').textContent =
    groups.length + ' 個賣家';

  // ------------------------------
  // 建立每個賣家區塊
  // ------------------------------

  for (const group of groups) {

    const wrapper = el(
      'section',
      'cart-seller-group'
    );

    const header = el(
      'div',
      'cart-seller-head'
    );

    const headerLeft = el(
      'div',
      'cart-seller-head-left'
    );

    const available = group.items.filter(
      (data) => data.active
    );

    const checked =
      available.length > 0 &&
      available.every(
        (data) => selected.has(data.key)
      );

    // 賣家全選框
    const checkbox = labelCheckbox(
      checked,
      cartBusy || available.length === 0,
      '全選 ' + group.name + ' 商品'
    );

    // 只有全部商品勾選時，才顯示勾選狀態
    checkbox.indeterminate = false;

    checkbox.addEventListener('change', () => {

      available.forEach((data) => {

        if (checkbox.checked) {
          selected.add(data.key);
        } else {
          selected.delete(data.key);
        }
      });

      render();
    });

    headerLeft.append(
      checkbox,
      el('span', 'cart-store-mark', '⌂'),
      el('span', 'cart-seller-name', group.name)
    );

    header.append(
      headerLeft,
      el(
        'span',
        'cart-seller-count',
        group.items.length + ' 件商品'
      )
    );

    wrapper.append(header);


    // ----------------------------------
    // 已選商品的共同配送方式
    // ----------------------------------

    const chosenItems = group.items.filter(
        (data) => data.active && selected.has(data.key)
    );

    // 一件商品的配送方式已顯示在商品資訊中，
    // 只有勾選兩件以上時才額外顯示共同配送方式。
    if (chosenItems.length >= 2) {

        // 取第一件商品的配送方式作為初始集合，
        // 再與後續商品逐一取交集。
        const sharedMethods = chosenItems.slice(1).reduce(
            (common, data) =>
                common.filter((method) =>
                    data.shippingMethods.includes(method)
                ),
            [...chosenItems[0].shippingMethods]
        );

        const hasSharedMethods = sharedMethods.length > 0;

        const shippingSummary = el(
            'div',
            'cart-shared-shipping' +
                (hasSharedMethods ? '' : ' is-warning')
        );

        if (hasSharedMethods) {

            const methodNames = sharedMethods
                .map((method) => SHIPPING_LABELS[method] || method)
                .join('、');

            shippingSummary.textContent =
                `已選 ${chosenItems.length} 件商品，` +
                `共同支援配送：${methodNames}`;

        } else {

            shippingSummary.textContent =
                `已選 ${chosenItems.length} 件商品沒有共同配送方式，` +
                '請調整勾選或分開結帳。';

        }

        wrapper.append(shippingSummary);
    }


    // 將該賣家的所有商品加入畫面
    group.items.forEach((data) => {
      wrapper.append(itemNode(data));
    });

    container.append(wrapper);
  }

  // ------------------------------
  // 全部商品全選
  // ------------------------------

  const available = all.filter(
    (data) => data.active
  );

  const checked =
    available.length > 0 &&
    available.every(
      (data) => selected.has(data.key)
    );

  const selectAll = $('cart-select-all-top');

  selectAll.checked = checked;

  // 不使用部分選取狀態
  selectAll.indeterminate = false;

  selectAll.disabled =
    cartBusy || available.length === 0;

  // ------------------------------
  // 計算勾選商品數量與總金額
  // ------------------------------

  const selectedItems = available.filter(
    (data) => selected.has(data.key)
  );

  const count = selectedItems.reduce(
    (sum, data) => sum + data.item.qty,
    0
  );

  const subtotal = selectedItems.reduce(
    (sum, data) => sum + data.price * data.item.qty,
    0
  );

  $('cart-selected-count').textContent =
    count + ' 件';

  $('cart-subtotal').textContent =
    money(subtotal);

  $('cart-total').textContent =
    money(subtotal);

  $('cart-checkout').disabled =
    cartBusy || count === 0;
}


// ==========================================
// 7. 結帳資料整理
// ==========================================

const CHECKOUT_KEY = 'checkoutSelection';

// 轉換商品運送方式
function checkoutMethods(product) {

  const aliases = {
    meet: 'meet',
    '校內面交': 'meet',
    '面交': 'meet',

    seven: 'seven',
    '7-ELEVEN': 'seven',
    '7-11': 'seven',
    '7-ELEVEN 取貨': 'seven',

    family: 'family',
    '全家': 'family',
    '全家取貨': 'family',

    post: 'post',
    '郵寄': 'post',
    '郵寄包裹': 'post',

    store: 'store',
    '超商取貨': 'store',
    '超商取貨 (7-11 / 全家)': 'store',
    '超商取貨（7-11／全家）': 'store',
    '超商取貨（7-11 / 全家）': 'store'
  };

  const source =
    product.shippingMethods ??
    product.shipping ??
    [];

  const list = Array.isArray(source)
    ? source
    : [source];

  const methods = list
    .map((value) => aliases[String(value).trim()])
    .filter(Boolean);

  // 超商取貨展開為 7-ELEVEN 和全家
  return [
    ...new Set(
      methods.flatMap((value) =>
        value === 'store'
          ? ['seven', 'family']
          : [value]
      )
    )
  ];
}

// 將勾選商品交給結帳頁
function openCheckout() {

  currentView();

  const chosen = currentItems
    .map(details)
    .filter(
      (data) =>
        selected.has(data.key) &&
        data.active
    );

  if (chosen.length === 0) {

    notice('請先勾選可以購買的商品。', true);
    return;
  }

  // ------------------------------
  // 檢查商品運送方式
  // ------------------------------

  const invalidShipping = chosen.filter(
    (data) =>
      checkoutMethods(
        currentProducts.get(
          String(data.item.productId)
        ) || {}
      ).length === 0
  );

  if (invalidShipping.length > 0) {

    notice(
      '以下商品的配送方式尚未明確指定，暫時無法進入結帳：' +
      invalidShipping.map(
        (data) => data.name
      ).join('、') +
      '。請確認商品已設定支援的運送方式。',
      true
    );

    return;
  }

  // ------------------------------
  // 整理要結帳的商品
  // ------------------------------

  const items = chosen.map((data) => {

    const product = currentProducts.get(
      String(data.item.productId)
    );

    return {
      productId: String(data.item.productId),
      variant: String(
        data.item.variant || 'default'
      ),
      sellerId: data.sellerId,
      sellerName: data.sellerName,
      name: data.name,
      image: data.image,
      price: data.price,
      quantity: data.item.qty,
      shippingMethods: checkoutMethods(product)
    };
  });

  // ------------------------------
  // 檢查同賣家商品的共同運送方式
  // ------------------------------

  const sellerMethods = new Map();

  for (const item of items) {

    const sellerId = String(item.sellerId);

    if (!sellerMethods.has(sellerId)) {

      sellerMethods.set(sellerId, {
        name: item.sellerName,
        methods: new Set(item.shippingMethods)
      });

      continue;
    }

    const seller = sellerMethods.get(sellerId);

    seller.methods = new Set(
      [...seller.methods].filter(
        (method) =>
          item.shippingMethods.includes(method)
      )
    );
  }

  const invalidSellers = [
    ...sellerMethods.values()
  ].filter(
    (seller) => seller.methods.size === 0
  );

  if (invalidSellers.length > 0) {

    notice(
      '以下賣家的商品沒有共同配送方式：' +
      invalidSellers.map(
        (seller) => seller.name
      ).join('、') +
      '。請調整勾選商品或分開結帳。',
      true
    );

    return;
  }

  // ------------------------------
  // 將結帳資料暫存後跳轉頁面
  // ------------------------------

  // 運費交由訂單後端計算
  const sellerFees = {};

  try {

    sessionStorage.setItem(
      CHECKOUT_KEY,
      JSON.stringify({
        items,
        sellerFees
      })
    );

    window.location.assign('./checkout.html');

  } catch (error) {

    console.error(error);

    notice(
      '無法暫存結帳資料，請確認瀏覽器是否允許 sessionStorage。',
      true
    );
  }
}


// ==========================================
// 8. 初始化購物車頁面
// ==========================================

async function init() {

  // ------------------------------
  // 全選按鈕
  // ------------------------------

  $('cart-select-all-top').addEventListener(
    'change',
    (event) => {

      currentView();

      const available = currentItems
        .map(details)
        .filter(
          (data) => data.active
        );

      for (const data of available) {

        if (event.target.checked) {
          selected.add(data.key);
        } else {
          selected.delete(data.key);
        }
      }

      render();
    }
  );

  // ------------------------------
  // 前往結帳
  // ------------------------------

  $('cart-checkout').addEventListener(
    'click',
    openCheckout
  );

  // ------------------------------
  // 示範模式
  // ------------------------------

  if (DEMO) {

    $('cart-preview-hint').hidden = false;

    $('cart-reset-demo').addEventListener(
      'click',
      () => {

        demoItems = defaultDemoItems();

        selected.clear();

        notice('');
        render();
      }
    );
  }

  // ------------------------------
  // 正式模式：讀取 MongoDB 購物車
  // ------------------------------


if (!DEMO) {

    notice("正在載入購物車…");

    try {

        // 1. 從 MongoDB 取得購物車
        await loadCartFromBackend();

        notice("");

        // 2. 檢查最新庫存，自動調整超量商品
        await autoAdjustCartQuantities();

    } catch (error) {

        console.error("載入購物車失敗：", error);

        notice(
            error.message ||
            "無法載入購物車，請稍後重試。",
            true
        );
    }
}


  // 顯示購物車
  render();
}

init();
