import { fetchMyProducts } from "../product/productApi.js";
import {
  escapeHTML,
  formatDateTime,
  formatShipping,
  isSafeImageUrl,
  normalizeProduct,
} from "../product/productFormat.js";
import { attachImageFallback, renderStatusMessage } from "../product/productUi.js";
import { initProductEditModal, openEditModal } from "./productEditModal.js";

let myProducts = [];
let currentFilter = "全部商品";
let requestVersion = 0;
let isLoading = false;
let loadError = null;

function showListStatus(message, { isError = false, showRetry = false } = {}) {
  const cardsArea = document.getElementById("self-cards-area");
  const emptyState = document.getElementById("self-empty-state");
  if (emptyState) emptyState.hidden = true;
  renderStatusMessage(cardsArea, message, {
    isError,
    onRetry: showRetry ? () => loadMyProducts() : null,
  });
}

/**
 * 向後端取得目前登入會員在資料庫中的所有商品（GET /api/products/mine）。
 * 使用遞增 requestVersion 避免較晚返回的舊請求覆蓋最新畫面。
 */
export async function loadMyProducts() {
  const currentVersion = ++requestVersion;
  isLoading = true;
  loadError = null;

  const titleEl = document.getElementById("filter-title");
  if (titleEl) titleEl.textContent = currentFilter;
  showListStatus("商品載入中…");

  try {
    const result = await fetchMyProducts();
    if (currentVersion !== requestVersion) return;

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
    showListStatus(loadError, { isError: true, showRetry: true });
  }
}

/**
 * 切換商品篩選條件並重新渲染個人商品列表。
 */
export function setProductFilter(filter) {
  currentFilter = filter || "全部商品";
  renderSelfCards();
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

/**
 * 依目前側邊欄篩選條件繪製個人商品管理卡片。
 */
export function renderSelfCards() {
  const cardsArea = document.getElementById("self-cards-area");
  const emptyState = document.getElementById("self-empty-state");
  const titleEl = document.getElementById("filter-title");
  const countBadge = document.getElementById("product-count-badge");

  if (!cardsArea) return;
  if (titleEl) titleEl.textContent = currentFilter;

  if (isLoading) {
    showListStatus("商品載入中…");
    return;
  }

  if (loadError) {
    showListStatus(loadError, { isError: true, showRetry: true });
    return;
  }

  cardsArea.replaceChildren();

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

    attachImageFallback(col.querySelector("img.card-img-top"));

    col.querySelector(".btn-edit").addEventListener("click", () => openEditModal(product));
    col.querySelector(".btn-toggle-status").addEventListener("click", () => toggleProductStatus(product.id));
    col.querySelector(".btn-delete").addEventListener("click", () => deleteProduct(product.id));

    cardsArea.appendChild(col);
  });
}

/**
 * 初始化個人頁面的商品管理區與編輯彈窗，並首次從後端載入會員商品。
 */
export function initSelfProducts() {
  initProductEditModal({
    onUpdated: (updatedProduct) => {
      const normalized = normalizeProduct(updatedProduct);
      const index = myProducts.findIndex((p) => String(p.id) === String(normalized.id));
      if (index !== -1) {
        myProducts[index] = normalized;
      }
      renderSelfCards();
    },
  });
  loadMyProducts();
}
