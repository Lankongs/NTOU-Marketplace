import { fetchProducts } from "./product/productApi.js";
import { buildProductFilters, getActiveFilterLabels } from "./product/browseFilters.mjs";
import { applyCatalogEvent } from "./product/catalogSync.mjs";
import { closeCatalogStream, subscribeCatalogStream } from "./product/productCatalogStream.js";
import {
  escapeHTML,
  formatDateTime,
  formatShipping,
  isSafeImageUrl,
  normalizeCardTags,
} from "./product/productFormat.js";
import { attachImageFallback, renderStatusMessage } from "./product/productUi.js";
import {
  renderProductCardSkeletons,
  markBusy,
  triggerFadeIn,
} from "./loading/index.js";

import {
  DEFAULT_CATEGORY,
  fetchProductCategories,
  renderCategorySidebar,
} from "./product/productCategories.mjs";

const CURRENT_CATEGORY = "last_page";

let requestVersion = 0;
let currentProducts = [];
let currentFilters = {};
let currentCategoryName = DEFAULT_CATEGORY;
let isListLoaded = false;

/**
 * 同步左側側邊欄分類連結的高亮樣式，確保初始載入與切換分類時顯示一致。
 */
function syncSidebarActiveState(categoryName) {
  const sidebarLinks = document.querySelectorAll(".sidebar .nav-link");
  sidebarLinks.forEach((link) => {
    const isActive = link.textContent.trim() === categoryName;
    link.classList.toggle("fw-bold", isActive);
    link.classList.toggle("text-primary", isActive);
  });
}

/**
 * 將單筆商品資料繪製成 Bootstrap 卡片並加入主畫面容器。
 * 所有動態文字皆經過 escapeHTML 跳脫，圖片則驗證路徑並提供載入失敗備援。
 */
function renderCardToDOM(productData) {
  const cardsArea = document.getElementById("cards-lists-area");
  if (!cardsArea) return;

  const tags = normalizeCardTags(productData);
  const currentAuctionPrice = productData.currentPrice ?? productData.startPrice ?? 0;
  const priceInfo =
    productData.type === "direct"
      ? `價格：NT$ ${escapeHTML(productData.price ?? 0)} | 庫存：${escapeHTML(productData.quantity ?? 0)}`
      : `目前出價：NT$ ${escapeHTML(currentAuctionPrice)} | 結標時間：${escapeHTML(formatDateTime(productData.endTime, ""))}`;

  const typeBadge =
    productData.type === "direct"
      ? `<span class="badge bg-success">直購</span>`
      : `<span class="badge bg-danger">競標</span>`;

  const isSold =
    productData.status === "sold" ||
    (productData.type === "direct" &&
      productData.quantity != null &&
      Number(productData.quantity) <= 0);
  const statusBadge = isSold ? `<span class="badge bg-dark ms-1">已售出</span>` : "";

  // 相容舊資料：若商品仍帶有「推薦」標籤則不重複顯示於卡片上
  const displayTags = tags.filter((tag) => tag !== DEFAULT_CATEGORY);
  const tagsBadgesHTML = displayTags
    .map(
      (tag) =>
        `<span class="badge bg-secondary-subtle text-secondary-emphasis me-1">${escapeHTML(tag)}</span>`,
    )
    .join("");

  const hasSafeImage = isSafeImageUrl(productData.image);
  const imageHTML = hasSafeImage
    ? `<img src="${escapeHTML(productData.image.trim())}" class="card-img-top" style="height: 180px; object-fit: cover;" alt="${escapeHTML(productData.name || "商品照片")}" loading="lazy" decoding="async">`
    : `<div class="card-img-top bg-light d-flex align-items-center justify-content-center text-muted" style="height: 180px;">無商品照片</div>`;

  const cardElement = document.createElement("button");
  cardElement.type = "button";
  cardElement.className = `card m-2 shadow-sm col text-start p-0 border ${isSold ? "bg-light opacity-75" : "bg-white"}`;
  cardElement.style.width = "18rem";
  cardElement.style.cursor = "pointer";
  cardElement.dataset.tags = tags.join(",");
  cardElement.innerHTML = `
        ${imageHTML}
        <div class="card-body">
          <div class="d-flex justify-content-between align-items-center mb-2">
            <h5 class="card-title mb-0 text-dark">${escapeHTML(productData.name || "未命名商品")}</h5>
            <div>${typeBadge}${statusBadge}</div>
          </div>
          <div class="mb-2">${tagsBadgesHTML}</div>
          <p class="card-text text-muted small">${escapeHTML(productData.desc || "無詳細介紹")}</p>
          <p class="card-text fw-bold mb-1 text-dark">${priceInfo}</p>
          <small class="text-secondary">運送方式：${escapeHTML(formatShipping(productData.shipping))}</small>
        </div>
      `;

  attachImageFallback(cardElement.querySelector("img.card-img-top"));

  // 點擊卡片跳轉至商品詳細頁 cardInfo.html，由詳情頁向後端查詢最新完整商品資料
  cardElement.addEventListener("click", () => {
    const query = productData.id ? `?id=${encodeURIComponent(productData.id)}` : "";
    window.location.assign(`./cardInfo.html${query}`);
  });

  cardsArea.appendChild(cardElement);
}

function renderProductList(products, categoryName, keyword) {
  const cardsArea = document.getElementById("cards-lists-area");
  if (!cardsArea) return;

  cardsArea.replaceChildren();
  markBusy(cardsArea, false);
  if (products.length === 0) {
    renderStatusMessage(
      cardsArea,
      keyword ? "找不到符合搜尋條件的商品。" : `目前「${categoryName}」尚無商品。`,
    );
    return;
  }

  products.forEach((productData) => renderCardToDOM(productData));
  triggerFadeIn(cardsArea);
}

/**
 * 依據目前選中的分類向後端取得商品並重新渲染畫面。
 * 使用遞增 requestVersion 防止快速連點分類時，較晚返回的舊請求覆蓋新結果。
 */
async function renderCardsByCategory() {
  const categoryName = sessionStorage.getItem(CURRENT_CATEGORY) || DEFAULT_CATEGORY;
  const filters = buildProductFilters(window.location.search, categoryName);
  currentCategoryName = categoryName;
  currentFilters = filters;
  const keyword = filters.keyword || "";
  const activeFiltersEl = document.getElementById("active-product-filters");
  if (activeFiltersEl) {
    const labels = getActiveFilterLabels(filters);
    activeFiltersEl.replaceChildren();
    activeFiltersEl.hidden = labels.length === 0;
    if (labels.length > 0) {
      const labelEl = document.createElement("span");
      labelEl.className = "text-muted small me-1";
      labelEl.textContent = "目前條件：";
      activeFiltersEl.appendChild(labelEl);
      for (const label of labels) {
        const chip = document.createElement("span");
        chip.className = "badge rounded-pill bg-light text-dark border";
        chip.textContent = label;
        activeFiltersEl.appendChild(chip);
      }
    }
  }
  const titleEl = document.getElementById("category-title");
  if (titleEl) {
    titleEl.textContent = keyword
      ? `「${keyword}」的搜尋結果${categoryName !== DEFAULT_CATEGORY ? ` · ${categoryName}` : ""}`
      : categoryName;
  }

  const cardsArea = document.getElementById("cards-lists-area");
  if (!cardsArea) return;

  const currentVersion = ++requestVersion;
  isListLoaded = false;
  renderProductCardSkeletons(cardsArea, 8);

  try {
    const products = await fetchProducts(filters);
    if (currentVersion !== requestVersion) return;

    currentProducts = products;
    isListLoaded = true;
    renderProductList(currentProducts, categoryName, keyword);
  } catch (error) {
    if (currentVersion !== requestVersion) return;
    isListLoaded = false;
    markBusy(cardsArea, false);
    const message =
      error instanceof TypeError
        ? "無法連線至伺服器，請確認 Spring Boot 後端仍在執行。"
        : error.message || "載入商品失敗，請稍後再試。";
    renderStatusMessage(cardsArea, message, {
      isError: true,
      onRetry: () => renderCardsByCategory(),
    });
  }
}

/**
 * 綁定左側分類導覽列點擊事件（事件委派），切換分類並重新向後端查詢商品。
 */
function bindSidebarLinks() {
  const sidebar = document.querySelector(".sidebar");
  if (!sidebar) return;

  sidebar.addEventListener("click", (event) => {
    const link = event.target?.closest?.(".nav-link");
    if (!link) return;
    event.preventDefault();
    const selectedCategory = link.dataset.category || link.textContent.trim();
    if (!selectedCategory) return;

    syncSidebarActiveState(selectedCategory);
    sessionStorage.setItem(CURRENT_CATEGORY, selectedCategory);
    renderCardsByCategory();
  });
}

function handleCatalogStreamEvent(event) {
  if (!isListLoaded) return;
  const result = applyCatalogEvent(currentProducts, event, currentFilters);
  if (!result.changed) return;
  currentProducts = result.products;
  renderProductList(currentProducts, currentCategoryName, currentFilters.keyword || "");
}

/**
 * 首頁商品列表初始化：載入分類選單、設定預設分類、同步側邊欄高亮、綁定事件並首次載入商品。
 */
async function initCardsList() {
  const categories = await fetchProductCategories();
  renderCategorySidebar(document.getElementById("category-list"), categories);

  const savedCategory = sessionStorage.getItem(CURRENT_CATEGORY);
  const isValidSaved =
    savedCategory === DEFAULT_CATEGORY ||
    (savedCategory && categories.includes(savedCategory));
  const currentCategory = isValidSaved ? savedCategory : DEFAULT_CATEGORY;
  sessionStorage.setItem(CURRENT_CATEGORY, currentCategory);

  syncSidebarActiveState(currentCategory);
  bindSidebarLinks();
  renderCardsByCategory();
  subscribeCatalogStream({
    onEvent: handleCatalogStreamEvent,
    onReconnect: () => renderCardsByCategory(),
  });
}

window.addEventListener("pagehide", closeCatalogStream);
window.addEventListener("DOMContentLoaded", initCardsList);
