import { api } from '../auth/api.js';
import {
  deleteProduct as deleteProductApi,
  delistProduct,
  fetchMyProducts,
  relistProduct,
} from "../product/productApi.js";
import {
  escapeHTML,
  formatDateTime,
  formatShipping,
  isSafeImageUrl,
  normalizeProduct,
} from "../product/productFormat.js";
import { attachImageFallback, renderStatusMessage } from "../product/productUi.js";
import { initProductEditModal, openEditModal } from "./productEditModal.js";
import { renderProductCardSkeletons, markBusy } from "../loading/index.js";

let myProducts = [];
let currentFilter = "全部商品";
let requestVersion = 0;
let isLoading = false;
let loadError = null;
const pendingStatusIds = new Set();
const pendingDeleteIds = new Set();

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
  const cardsArea = document.getElementById("self-cards-area");
  const emptyState = document.getElementById("self-empty-state");
  if (emptyState) emptyState.hidden = true;
  renderProductCardSkeletons(cardsArea, 4, { wrapCol: true });

  try {
    const result = await fetchMyProducts();
    if (currentVersion !== requestVersion) return;

    myProducts = result.map(normalizeProduct);
    isLoading = false;
    renderSelfCards();
  } catch (error) {
    if (currentVersion !== requestVersion) return;
    isLoading = false;
    markBusy(cardsArea, false);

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

function isSoldProduct(product) {
  return (
    product.status === "sold" ||
    (product.type === "direct" &&
      product.quantity != null &&
      Number(product.quantity) <= 0)
  );
}

/**
 * 串接後端上下架 API（PATCH /api/products/{id}/delist、/relist），目前前端僅開放直購商品操作。
 */
async function toggleProductStatus(productId, buttonEl) {
  const idKey = String(productId);
  if (pendingStatusIds.has(idKey)) return;

  const target = myProducts.find((c) => String(c.id) === idKey);
  if (!target) return;

  if (isSoldProduct(target)) {
    alert("此商品已售出，無法切換上下架狀態！");
    return;
  }

  if (target.type !== "direct") {
    alert("目前僅支援下架／重新上架直購商品！");
    return;
  }

  const willDelist = target.status !== "delisted";
  const actionText = willDelist ? "下架" : "重新上架";

  if (!confirm(`確定要將「${target.name || "此商品"}」${actionText}嗎？`)) return;

  pendingStatusIds.add(idKey);
  if (buttonEl) {
    buttonEl.disabled = true;
    buttonEl.textContent = "處理中…";
  }

  let shouldReload = false;
  let redirected = false;
  try {
    const updated = willDelist
      ? await delistProduct(target.id)
      : await relistProduct(target.id);

    const normalized = normalizeProduct(updated);
    const index = myProducts.findIndex((p) => String(p.id) === String(normalized.id));
    if (index !== -1) {
      myProducts[index] = normalized;
    }
    alert(`商品「${normalized.name || target.name}」已${actionText}！`);
  } catch (error) {
    if (error?.status === 401) {
      redirected = true;
      alert("請先登入後再操作商品狀態。");
      window.location.assign("./login.html");
      return;
    }
    if (error?.status === 409) {
      alert(error.message || "商品目前的狀態已變動，將重新載入最新列表。");
      shouldReload = true;
    } else {
      const message =
        error instanceof TypeError
          ? "無法連線至伺服器，請確認 Spring Boot 後端仍在執行。"
          : error.message || `${actionText}商品失敗，請稍後再試。`;
      alert(message);
    }
  } finally {
    pendingStatusIds.delete(idKey);
    if (redirected) return;
    if (shouldReload) {
      loadMyProducts();
    } else {
      renderSelfCards();
    }
  }
}

/**
 * 串接後端刪除商品 API（DELETE /api/products/{id}），僅允許刪除已下架或已售出商品，
 * 並於送出前進行兩次確認。
 */
async function deleteProduct(productId, buttonEl) {
  const idKey = String(productId);
  if (pendingDeleteIds.has(idKey)) return;

  const target = myProducts.find((c) => String(c.id) === idKey);
  if (!target) return;

  if (!isSoldProduct(target) && target.status !== "delisted") {
    alert("販售中的商品不可刪除，請先下架。");
    return;
  }

  const productName = target.name || "此商品";
  if (!confirm(`確定要刪除商品「${productName}」嗎？`)) return;
  if (!confirm(`再次確認：刪除「${productName}」後將無法復原，確定要永久刪除嗎？`)) return;

  pendingDeleteIds.add(idKey);
  if (buttonEl) {
    buttonEl.disabled = true;
    buttonEl.textContent = "刪除中…";
  }

  let shouldReload = false;
  let redirected = false;
  try {
    await deleteProductApi(target.id);
    myProducts = myProducts.filter((p) => String(p.id) !== idKey);
  } catch (error) {
    if (error?.status === 401) {
      redirected = true;
      alert("請先登入後再刪除商品。");
      window.location.assign("./login.html");
      return;
    }
    if (error?.status === 409) {
      alert(error.message || "目前無法刪除此商品，將重新載入最新列表。");
      shouldReload = true;
    } else if (error?.status === 404) {
      alert(error.message || "此商品已不存在，將重新載入最新列表。");
      shouldReload = true;
    } else {
      const message =
        error instanceof TypeError
          ? "無法連線至伺服器，請確認 Spring Boot 後端仍在執行。"
          : error.message || "刪除商品失敗，請稍後再試。";
      alert(message);
    }
  } finally {
    pendingDeleteIds.delete(idKey);
    if (redirected) return;
    if (shouldReload) {
      loadMyProducts();
    } else {
      renderSelfCards();
    }
  }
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
    if (emptyState) emptyState.hidden = true;
    renderProductCardSkeletons(cardsArea, 4, { wrapCol: true });
    return;
  }

  if (loadError) {
    markBusy(cardsArea, false);
    showListStatus(loadError, { isError: true, showRetry: true });
    return;
  }

  cardsArea.replaceChildren();
  markBusy(cardsArea, false);

  const filtered = myProducts.filter((product) => {
    if (currentFilter === "全部商品") return true;
    if (currentFilter === "販售中") {
      return !isSoldProduct(product) && (product.status === "selling" || product.status === "active");
    }
    if (currentFilter === "已下架") return !isSoldProduct(product) && product.status === "delisted";
    if (currentFilter === "已售出") return isSoldProduct(product);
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
    const isSold = isSoldProduct(product);
    const isDelisted = !isSold && product.status === "delisted";
    const isSelling = !isSold && !isDelisted;
    const canCopy = isDelisted && !product.auctionHold && !product.auctionOrdered && !product.republished;
    const isStatusBusy = pendingStatusIds.has(String(product.id));
    const isDeleteBusy = pendingDeleteIds.has(String(product.id));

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
            ${product.type === "direct" ? `<button type="button" class="btn btn-outline-primary btn-sm flex-fill btn-edit" data-id="${safeId}" ${isSold ? 'disabled title="已售出商品無法編輯"' : ""}>
              <i class="bi bi-pencil-square me-1"></i>編輯
            </button>` : ""}
            ${product.type === "auction" ? (isDelisted ?
              `<button type="button" class="btn btn-outline-success btn-sm flex-fill btn-copy" ${canCopy ? "" : "disabled"}>
                ${product.auctionHold ? "等待審核" : product.republished ? "已重新刊登" : product.auctionOrdered ? "已建立訂單" : "重新刊登"}
              </button>` : "") :
              `<button type="button" class="btn btn-sm flex-fill btn-toggle-status ${isDelisted ? "btn-outline-success" : "btn-outline-warning"}"
                data-id="${safeId}" data-delisted="${isDelisted}" ${isSold || isStatusBusy ? "disabled" : ""}>
                ${isStatusBusy ? "處理中…" : isDelisted ? "重新上架" : isSold ? "已售出" : "下架"}
              </button>`}
            <button type="button" class="btn btn-outline-danger btn-sm btn-delete" data-id="${safeId}" ${product.auctionHold ? 'disabled title="暫停競標須等待管理員處理"' : isSelling || isDeleteBusy ? `disabled title="${isSelling ? "販售中商品無法刪除，請先下架" : "處理中"}"` : 'title="刪除商品"'}>
              ${product.auctionHold ? "暫停中" : isDeleteBusy ? "刪除中…" : "刪除"}
            </button>
          </div>
        </div>
      </div>
    `;

    attachImageFallback(col.querySelector("img.card-img-top"));

    col.querySelector(".btn-edit")?.addEventListener("click", () => openEditModal(product));
    const toggleBtn = col.querySelector(".btn-toggle-status");
    col.querySelector(".btn-copy")?.addEventListener("click", () => {
      window.location.assign("./addProducts.html?republish=" + encodeURIComponent(product.id));
    });
    toggleBtn?.addEventListener("click", () => toggleProductStatus(product.id, toggleBtn));
    const deleteBtn = col.querySelector(".btn-delete");
    deleteBtn.addEventListener("click", () => deleteProduct(product.id, deleteBtn));

    cardsArea.appendChild(col);
  });
  api('/api/auth/me').then(({ user }) => {
    if (user.tradingStatus !== 'SUSPENDED') return;
    cardsArea.querySelectorAll('.btn-toggle-status[data-delisted="true"], .btn-copy, .btn-edit').forEach(button => {
      button.disabled = true;
      button.title = '交易停權中';
    });
  }).catch(() => {});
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
