import { api } from "../auth/api.js";

let myProducts = [];
let currentFilter = "全部商品";
let currentEditingId = null;
let requestVersion = 0;
let isLoading = false;
let loadError = null;

/**
 * 將動態文字轉成安全 HTML 實體，避免商品名稱、描述等欄位造成 XSS。
 */
function escapeHTML(value) {
  return String(value ?? "").replace(/[&<>"']/g, (char) => ({
    "&": "&amp;",
    "<": "&lt;",
    ">": "&gt;",
    '"': "&quot;",
    "'": "&#39;",
  }[char]));
}

/**
 * 檢查圖片網址是否屬於允許的安全路徑，防止惡意協議被寫入 img src。
 */
function isSafeImageUrl(url) {
  if (typeof url !== "string") return false;
  const trimmed = url.trim();
  return /^(\/api\/products\/images\/[A-Za-z0-9_-]+|data:image\/|https?:\/\/)/i.test(trimmed);
}

/**
 * 將運送方式正規化為字串陣列，相容陣列與舊版單一字串。
 */
function normalizeShipping(shipping) {
  if (Array.isArray(shipping)) {
    return shipping
      .filter((item) => typeof item === "string" && item.trim())
      .map((item) => item.trim());
  }
  if (typeof shipping === "string" && shipping.trim()) {
    return [shipping.trim()];
  }
  return [];
}

/**
 * 將運送方式正規化為卡片顯示文字。
 */
function formatShipping(shipping) {
  const list = normalizeShipping(shipping);
  return list.length > 0 ? list.join("、") : "未指定";
}

/**
 * 正規化後端回傳的商品資料：
 * - 若舊資料沒有 status 欄位，比照後端查詢規則視為 selling（販售中）。
 */
function normalizeProduct(product) {
  const status =
    product?.status === "delisted"
      ? "delisted"
      : product?.status === "sold"
        ? "sold"
        : "selling";

  return {
    ...product,
    id: product?.id != null ? String(product.id) : "",
    status,
    tags: Array.isArray(product?.tags) ? product.tags : [],
    shipping: normalizeShipping(product?.shipping),
  };
}

// 將結標時間（含 ISO-8601 Instant）轉為本地時間顯示（YYYY/MM/DD HH:mm）
function formatDateTime(rawTime) {
  if (!rawTime) return "未指定";
  const date = new Date(rawTime);
  if (Number.isNaN(date.getTime())) {
    return String(rawTime).replace(/-/g, "/").replace("T", " ");
  }
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  const h = String(date.getHours()).padStart(2, "0");
  const min = String(date.getMinutes()).padStart(2, "0");
  return `${y}/${m}/${d} ${h}:${min}`;
}

/**
 * 在商品卡片區顯示載入中或錯誤狀態訊息，必要時提供重新載入按鈕。
 */
function renderStatusMessage(message, { isError = false, showRetry = false } = {}) {
  const cardsArea = document.getElementById("self-cards-area");
  const emptyState = document.getElementById("self-empty-state");
  if (!cardsArea) return;

  if (emptyState) emptyState.hidden = true;
  cardsArea.replaceChildren();

  const wrapper = document.createElement("div");
  wrapper.className = "col-12 mt-3";

  const text = document.createElement("p");
  text.className = isError ? "text-danger mb-2" : "text-muted mb-2";
  text.textContent = message;
  wrapper.appendChild(text);

  if (showRetry) {
    const retryBtn = document.createElement("button");
    retryBtn.type = "button";
    retryBtn.className = "btn btn-outline-primary btn-sm";
    retryBtn.textContent = "重新載入";
    retryBtn.addEventListener("click", () => loadMyProducts());
    wrapper.appendChild(retryBtn);
  }

  cardsArea.appendChild(wrapper);
}

/**
 * 向後端取得目前登入會員在資料庫中的所有商品（GET /api/products/mine）。
 * 使用遞增 requestVersion 避免較晚返回的舊請求覆蓋最新畫面。
 */
async function loadMyProducts() {
  const currentVersion = ++requestVersion;
  isLoading = true;
  loadError = null;

  const titleEl = document.getElementById("filter-title");
  if (titleEl) titleEl.textContent = currentFilter;
  renderStatusMessage("商品載入中…");

  try {
    const result = await api("/api/products/mine", { cache: "no-store" });
    if (currentVersion !== requestVersion) return;

    if (!Array.isArray(result)) {
      throw new Error("後端商品資料格式錯誤。");
    }

    myProducts = result.map(normalizeProduct);
    isLoading = false;
    renderSelfCards();
  } catch (error) {
    if (currentVersion !== requestVersion) return;
    isLoading = false;

    if (error?.status === 401) {
      window.location.assign("./login.html");
      return;
    }

    loadError =
      error instanceof TypeError
        ? "無法連線至伺服器，請確認 Spring Boot 後端仍在執行。"
        : error.message || "載入商品失敗，請稍後再試。";
    renderStatusMessage(loadError, { isError: true, showRetry: true });
  }
}

// 畫面處理
function renderSelfCards() {
  const cardsArea = document.getElementById("self-cards-area");
  const emptyState = document.getElementById("self-empty-state");
  const titleEl = document.getElementById("filter-title");
  const countBadge = document.getElementById("product-count-badge");

  if (!cardsArea) return;
  if (titleEl) titleEl.textContent = currentFilter;

  if (isLoading) {
    renderStatusMessage("商品載入中…");
    return;
  }

  if (loadError) {
    renderStatusMessage(loadError, { isError: true, showRetry: true });
    return;
  }

  cardsArea.replaceChildren();

  // 依照側邊欄分類篩選資料庫取回的會員商品
  const filtered = myProducts.filter((product) => {
    if (currentFilter === "全部商品") return true;
    if (currentFilter === "販售中") return product.status === "selling" || product.status === "active";
    if (currentFilter === "已下架") return product.status === "delisted";
    if (currentFilter === "已售出") return product.status === "sold";
    if (currentFilter === "直購商品") return product.type === "direct";
    if (currentFilter === "競標商品") return product.type === "auction";
    return true;
  });

  if (countBadge) countBadge.textContent = `${filtered.length} 件`;

  if (filtered.length === 0) {
    if (emptyState) emptyState.hidden = false;
    return;
  }
  if (emptyState) emptyState.hidden = true;

  filtered.forEach((product) => {
    const isDelisted = product.status === "delisted";
    const isSold = product.status === "sold";

    const col = document.createElement("div");
    col.className = "col";

    const typeBadge =
      product.type === "direct"
        ? `<span class="badge bg-success">直購</span>`
        : `<span class="badge bg-danger">競標</span>`;

    let statusBadge = `<span class="badge bg-primary">販售中</span>`;
    if (isDelisted) {
      statusBadge = `<span class="badge bg-secondary">已下架</span>`;
    } else if (isSold) {
      statusBadge = `<span class="badge bg-dark">已售出</span>`;
    }

    const currentAuctionPrice = product.currentPrice ?? product.startPrice ?? 0;
    const priceText =
      product.type === "direct"
        ? `價格：NT$ ${escapeHTML(product.price ?? 0)} ｜ 庫存：${escapeHTML(product.quantity ?? 0)}`
        : `起標/目前出價：NT$ ${escapeHTML(currentAuctionPrice)} ｜ 結標時間：${escapeHTML(formatDateTime(product.endTime))}`;

    const hasSafeImage = isSafeImageUrl(product.image);
    const imageHTML = hasSafeImage
      ? `<img src="${escapeHTML(product.image.trim())}" class="card-img-top" style="height: 180px; object-fit: cover;" alt="${escapeHTML(product.name || "商品照片")}">`
      : `<div class="card-img-top bg-light d-flex align-items-center justify-content-center text-muted" style="height: 180px;">無商品照片</div>`;

    const safeName = escapeHTML(product.name || "未命名商品");
    const safeDesc = escapeHTML(product.desc || "無描述");
    const safeShipping = escapeHTML(formatShipping(product.shipping));
    const safeId = escapeHTML(product.id);

    col.innerHTML = `
      <div class="card h-100 shadow-sm border ${isDelisted || isSold ? "opacity-75 bg-light" : "bg-white"}">
        <div class="position-relative">
          ${imageHTML}
          <div class="position-absolute top-0 start-0 m-2 d-flex gap-1">
            ${typeBadge}
            ${statusBadge}
          </div>
        </div>
        <div class="card-body d-flex flex-column">
          <h5 class="card-title text-truncate mb-2 text-dark" title="${safeName}">${safeName}</h5>
          <p class="card-text text-muted small text-truncate mb-2">${safeDesc}</p>
          <p class="card-text fw-bold text-dark mb-1 small">${priceText}</p>
          <p class="card-text text-secondary small mb-3">運送方式：${safeShipping}</p>

          <div class="mt-auto pt-2 border-top d-flex gap-2 justify-content-between">
            <button type="button" class="btn btn-outline-primary btn-sm flex-fill btn-edit" data-id="${safeId}" ${isSold ? 'disabled title="已售出商品無法編輯"' : ""}>
              <i class="bi bi-pencil-square me-1"></i>編輯
            </button>
            <button type="button" class="btn ${isDelisted ? "btn-outline-success" : isSold ? "btn-outline-secondary" : "btn-outline-warning"} btn-sm flex-fill btn-toggle-status" data-id="${safeId}" data-delisted="${isDelisted}" ${isSold ? 'disabled title="已售出商品無法切換上下架"' : ""}>
              <i class="bi ${isDelisted ? "bi-arrow-up-circle" : isSold ? "bi-check-circle" : "bi-arrow-down-circle"} me-1"></i>${isDelisted ? "重新上架" : isSold ? "已售出" : "下架"}
            </button>
            <button type="button" class="btn btn-outline-danger btn-sm btn-delete" data-id="${safeId}" title="刪除商品">
              <i class="bi bi-trash"></i>
            </button>
          </div>
        </div>
      </div>
    `;

    // 若圖片載入失敗，替換成「無商品照片」佔位區塊
    const imgEl = col.querySelector("img.card-img-top");
    if (imgEl) {
      imgEl.addEventListener("error", () => {
        const placeholder = document.createElement("div");
        placeholder.className =
          "card-img-top bg-light d-flex align-items-center justify-content-center text-muted";
        placeholder.style.height = "180px";
        placeholder.textContent = "無商品照片";
        imgEl.replaceWith(placeholder);
      });
    }

    // 綁定編輯事件
    const editBtn = col.querySelector(".btn-edit");
    editBtn.addEventListener("click", () => openEditModal(product.id));

    // 綁定上下架事件
    const toggleBtn = col.querySelector(".btn-toggle-status");
    toggleBtn.addEventListener("click", () => toggleProductStatus(product.id));

    // 綁定刪除事件
    const deleteBtn = col.querySelector(".btn-delete");
    deleteBtn.addEventListener("click", () => deleteProduct(product.id));

    cardsArea.appendChild(col);
  });
}

// TODO：待串接後端上下架 API（PATCH /api/products/{id}/delist、/relist）
function toggleProductStatus(productId) {
  const target = myProducts.find((c) => String(c.id) === String(productId));
  if (!target) return;

  if (target.status === "sold") {
    alert("此商品已售出，無法切換上下架狀態！");
    return;
  }

  alert("商品上下架 API 尚未串接。");
}

// TODO：待串接後端刪除商品 API
function deleteProduct(productId) {
  const target = myProducts.find((c) => String(c.id) === String(productId));
  if (!target) return;

  alert("商品刪除 API 尚未串接。");
}

// 編輯畫面：從資料庫載入的 myProducts 預填編輯彈窗
function openEditModal(productId) {
  const product = myProducts.find((c) => String(c.id) === String(productId));
  if (!product) return;

  if (product.status === "sold") {
    alert("已售出商品無法編輯！");
    return;
  }

  currentEditingId = product.id;

  const idInput = document.getElementById("edit-prod-id");
  const nameInput = document.getElementById("edit-prod-name");
  const imageInput = document.getElementById("edit-prod-image");
  const priceInput = document.getElementById("edit-prod-price");
  const priceLabel = document.getElementById("edit-prod-price-label");
  const qtyInput = document.getElementById("edit-prod-quantity");
  const qtyContainer = document.getElementById("edit-prod-quantity-container");
  const descInput = document.getElementById("edit-prod-desc");

  if (idInput) idInput.value = product.id;
  if (nameInput) nameInput.value = product.name || "";
  if (imageInput) imageInput.value = "";
  if (descInput) descInput.value = product.desc || "";

  const currentShippings = normalizeShipping(product.shipping);
  document.querySelectorAll(".edit-prod-shipping-cb").forEach((cb) => {
    cb.checked = currentShippings.includes(cb.value);
  });

  if (product.type === "direct") {
    if (priceLabel) priceLabel.textContent = "直購價格 (NT$)";
    if (priceInput) priceInput.value = product.price ?? 0;
    if (qtyContainer) qtyContainer.hidden = false;
    if (qtyInput) qtyInput.value = product.quantity ?? 1;
  } else {
    if (priceLabel) priceLabel.textContent = "起標/目前價格 (NT$)";
    if (priceInput) priceInput.value = product.currentPrice ?? product.startPrice ?? 0;
    if (qtyContainer) qtyContainer.hidden = true;
  }

  const modalEl = document.getElementById("editProductModal");
  if (modalEl && window.bootstrap) {
    const modal = window.bootstrap.Modal.getOrCreateInstance(modalEl);
    modal.show();
  }
}

// TODO：待下一步串接後端商品編輯 API
function bindEditForm() {
  const form = document.getElementById("edit-product-form");
  if (!form) return;

  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    if (!currentEditingId) return;

    const selectedShippings = Array.from(
      document.querySelectorAll(".edit-prod-shipping-cb:checked")
    ).map((cb) => cb.value);
    if (selectedShippings.length === 0) {
      alert("請至少選擇一種運送方式！");
      return;
    }

    alert("商品編輯 API 尚未串接，待下一步整合後端更新功能。");
  });
}

// 點擊sidebar更新右半邊
function bindSidebar() {
  const links = document.querySelectorAll(".self-sidebar .nav-link");
  links.forEach((link) => {
    link.addEventListener("click", (e) => {
      e.preventDefault();
      const filter = link.getAttribute("data-filter") || link.textContent.trim();
      currentFilter = filter;

      links.forEach((l) => l.classList.remove("active", "fw-bold", "bg-primary", "text-white"));
      link.classList.add("active", "fw-bold", "bg-primary", "text-white");

      showSelfProducts();
      renderSelfCards();
    });
  });
}

// 前端測試：沒有會員 ID 前，運費暫存於目前瀏覽器分頁的 sessionStorage。
const SHIPPING_FEE_STORAGE_KEY = "ntou_marketplace_seller_shipping_fees_preview_v1";

function showSelfProducts() {
  document.getElementById("self-products-section").hidden = false;
  document.getElementById("self-shipping-section").hidden = true;
  document.getElementById("self-purchase-section").hidden = true;
  document.getElementById("self-sales-section").hidden = true;
  document.getElementById("self-sales-link").classList.remove("active", "fw-bold", "bg-primary", "text-white");
  document.getElementById("self-purchase-link").classList.remove("active", "fw-bold", "bg-primary", "text-white");
  document.getElementById("self-shipping-link").classList.remove("active", "fw-bold", "bg-primary", "text-white");
}

function showShippingSettings() {
  document.getElementById("self-products-section").hidden = true;
  document.getElementById("self-shipping-section").hidden = false;
  document.getElementById("self-purchase-section").hidden = true;
  document.getElementById("self-sales-section").hidden = true;
  document.getElementById("self-sales-link").classList.remove("active", "fw-bold", "bg-primary", "text-white");
  document.getElementById("self-purchase-link").classList.remove("active", "fw-bold", "bg-primary", "text-white");
  document.querySelectorAll(".self-sidebar [data-filter]").forEach((link) =>
    link.classList.remove("active", "fw-bold", "bg-primary", "text-white")
  );
  document.getElementById("self-shipping-link").classList.add("active", "fw-bold", "bg-primary", "text-white");
}

// 訂單只切換顯示區塊；原商品的分類、編輯、上下架照常運作。
function bindPurchaseNavigation() {
  document.getElementById("self-purchase-link").addEventListener("click", () => {
    document.getElementById("self-products-section").hidden = true;
    document.getElementById("self-shipping-section").hidden = true;
    document.getElementById("self-purchase-section").hidden = false;
    document.getElementById("self-sales-section").hidden = true;
    document.querySelectorAll(".self-sidebar [data-filter]").forEach((link) =>
      link.classList.remove("active", "fw-bold", "bg-primary", "text-white")
    );
    document.getElementById("self-shipping-link").classList.remove("active", "fw-bold", "bg-primary", "text-white");
    document.getElementById("self-sales-link").classList.remove("active", "fw-bold", "bg-primary", "text-white");
    document.getElementById("self-purchase-link").classList.add("active", "fw-bold", "bg-primary", "text-white");
  });
}

function bindShippingSettings() {
  const form = document.getElementById("shipping-settings-form");
  const notice = document.getElementById("shipping-settings-notice");
  document.getElementById("self-shipping-link").addEventListener("click", showShippingSettings);
  try {
    const saved = JSON.parse(sessionStorage.getItem(SHIPPING_FEE_STORAGE_KEY) || "null");
    if (saved && typeof saved === "object") {
      for (const name of ["seven", "family", "post"]) {
        const fee = saved[name];
        if (Number.isInteger(fee) && fee >= 0) document.getElementById(`shipping-fee-${name}`).value = String(fee);
      }
    }
  } catch (error) {
    console.warn("無法讀取測試運費設定", error);
  }
  form.addEventListener("submit", (event) => {
    event.preventDefault();
    if (!form.reportValidity()) return;
    const fees = {};
    for (const name of ["seven", "family", "post"]) {
      const input = document.getElementById(`shipping-fee-${name}`);
      const amount = Number(input.value);
      if (!input.value.trim() || !Number.isSafeInteger(amount) || amount < 0) {
        notice.className = "alert alert-danger";
        notice.textContent = "運費必須是 0 以上的整數。";
        notice.hidden = false;
        input.focus();
        return;
      }
      fees[name] = amount;
    }
    try {
      sessionStorage.setItem(SHIPPING_FEE_STORAGE_KEY, JSON.stringify({meet: 0, ...fees}));
      notice.className = "alert alert-success";
      notice.textContent = "已儲存前端測試運費。請回購物車重新勾選商品並進入結帳，才會帶入最新金額。";
    } catch {
      notice.className = "alert alert-danger";
      notice.textContent = "儲存失敗，請檢查瀏覽器是否允許 sessionStorage。";
    }
    notice.hidden = false;
  });
}

function bindSalesNavigation() {
  document.getElementById("self-sales-link").addEventListener("click", () => {
    document.getElementById("self-products-section").hidden = true;
    document.getElementById("self-shipping-section").hidden = true;
    document.getElementById("self-purchase-section").hidden = true;
    document.getElementById("self-sales-section").hidden = false;
    document.querySelectorAll(".self-sidebar [data-filter]").forEach((link) =>
      link.classList.remove("active", "fw-bold", "bg-primary", "text-white")
    );
    for (const id of ["self-purchase-link", "self-shipping-link"]) {
      document.getElementById(id).classList.remove("active", "fw-bold", "bg-primary", "text-white");
    }
    document.getElementById("self-sales-link").classList.add("active", "fw-bold", "bg-primary", "text-white");
  });
}

// 初始化
function initSelfPage() {
  bindSidebar();
  bindEditForm();
  bindShippingSettings();
  bindPurchaseNavigation();
  bindSalesNavigation();
  loadMyProducts();
  // 下單後自動開啟「我的購買訂單」，不影響原本側邊欄點擊行為。
  const requestedView = new URLSearchParams(window.location.search).get('view');
  if (requestedView === 'purchase') document.getElementById('self-purchase-link').click();
  else if (requestedView === 'sales') document.getElementById('self-sales-link').click();
}

window.addEventListener("DOMContentLoaded", initSelfPage);