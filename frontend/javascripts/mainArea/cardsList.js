import { api } from "../auth/api.js";

const STORAGE_KEY = "ntou_marketplace_cards";
const CURRENT_CATEGORY = "last_page";
const DEFAULT_CATEGORY = "推薦";

let requestVersion = 0;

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
 * 檢查圖片網址是否屬於允許的安全路徑，防止惡意協議（如 javascript:）被寫入 img src。
 */
function isSafeImageUrl(url) {
  if (typeof url !== "string") return false;
  const trimmed = url.trim();
  return /^(\/api\/products\/images\/[A-Za-z0-9_-]+|data:image\/|https?:\/\/)/i.test(trimmed);
}

/**
 * 將商品 tags 欄位正規化為字串陣列，避免後端舊資料為 null 時出錯。
 */
function normalizeCardTags(card) {
  if (Array.isArray(card?.tags) && card.tags.length > 0) {
    return card.tags;
  }
  return [];
}

/**
 * 將運送方式正規化為可顯示文字（同時相容陣列與舊版單一字串）。
 */
function formatShipping(shipping) {
  if (Array.isArray(shipping)) {
    const cleaned = shipping.filter((item) => typeof item === "string" && item.trim());
    return cleaned.length > 0 ? cleaned.join("、") : "未指定";
  }
  if (typeof shipping === "string" && shipping.trim()) {
    return shipping.trim();
  }
  return "未指定";
}

/**
 * 依分類名稱向後端查詢商品列表（GET /api/products）：
 * - 分類為「推薦」時不帶 tag，取得所有未下架商品。
 * - 其他分類則帶 ?tag=<分類> 由後端資料庫篩選。
 * 使用 cache: "no-store" 確保剛上架的商品能立即顯示。
 */
async function fetchProductsByCategory(categoryName) {
  const params = new URLSearchParams();
  if (categoryName && categoryName !== DEFAULT_CATEGORY) {
    params.set("tag", categoryName);
  }
  const query = params.toString();
  const path = query ? `/api/products?${query}` : "/api/products";
  const result = await api(path, { cache: "no-store" });
  if (!Array.isArray(result)) {
    throw new Error("後端商品資料格式錯誤。");
  }
  return result;
}

/**
 * 統一在商品列表區顯示載入中、無商品或錯誤訊息；
 * 當 showRetry 為 true 時會附上「重新載入」按鈕。
 */
function renderStatusMessage(message, { isError = false, showRetry = false } = {}) {
  const cardsArea = document.getElementById("cards-lists-area");
  if (!cardsArea) return;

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
    retryBtn.addEventListener("click", () => renderCardsByCategory());
    wrapper.appendChild(retryBtn);
  }

  cardsArea.appendChild(wrapper);
}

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
      : `目前出價：NT$ ${escapeHTML(currentAuctionPrice)} | 結標時間：${escapeHTML(formatDateTime(productData.endTime))}`;

  const typeBadge =
    productData.type === "direct"
      ? `<span class="badge bg-success">直購</span>`
      : `<span class="badge bg-danger">競標</span>`;

  const isSold = productData.status === "sold";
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
    ? `<img src="${escapeHTML(productData.image.trim())}" class="card-img-top" style="height: 180px; object-fit: cover;" alt="${escapeHTML(productData.name || "商品照片")}">`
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

  // 若圖片載入失敗，替換成「無商品照片」佔位區塊
  const imgEl = cardElement.querySelector("img.card-img-top");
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

  // 點擊卡片跳轉至商品詳細頁 cardInfo.html（暫保留寫入 ntou_selected_product 供詳情頁讀取）
  cardElement.addEventListener("click", () => {
    try {
      sessionStorage.setItem("ntou_selected_product", JSON.stringify(productData));
    } catch (e) {
      console.warn("暫存選取商品失敗：", e);
    }
    const query = productData.id ? `?id=${encodeURIComponent(productData.id)}` : "";
    window.location.assign(`./cardInfo.html${query}`);
  });

  cardsArea.appendChild(cardElement);
}

/**
 * 依據目前選中的分類向後端取得商品並重新渲染畫面。
 * 使用遞增 requestVersion 防止快速連點分類時，較晚返回的舊請求覆蓋新結果。
 */
async function renderCardsByCategory() {
  const categoryName = sessionStorage.getItem(CURRENT_CATEGORY) || DEFAULT_CATEGORY;
  const titleEl = document.getElementById("category-title");
  if (titleEl) {
    titleEl.textContent = categoryName;
  }

  const cardsArea = document.getElementById("cards-lists-area");
  if (!cardsArea) return;

  const currentVersion = ++requestVersion;
  renderStatusMessage("商品載入中…");

  try {
    const products = await fetchProductsByCategory(categoryName);
    if (currentVersion !== requestVersion) return;

    cardsArea.replaceChildren();
    if (products.length === 0) {
      renderStatusMessage(`目前「${categoryName}」尚無商品。`);
      return;
    }

    products.forEach((productData) => renderCardToDOM(productData));
  } catch (error) {
    if (currentVersion !== requestVersion) return;
    const message =
      error instanceof TypeError
        ? "無法連線至伺服器，請確認 Spring Boot 後端仍在執行。"
        : error.message || "載入商品失敗，請稍後再試。";
    renderStatusMessage(message, { isError: true, showRetry: true });
  }
}

/**
 * 綁定左側分類導覽列點擊事件，切換分類並重新向後端查詢商品。
 */
function bindSidebarLinks() {
  const sidebarLinks = document.querySelectorAll(".sidebar .nav-link");
  sidebarLinks.forEach((link) => {
    link.addEventListener("click", (event) => {
      event.preventDefault();
      const selectedCategory = link.textContent.trim();
      if (!selectedCategory) return;

      syncSidebarActiveState(selectedCategory);
      sessionStorage.setItem(CURRENT_CATEGORY, selectedCategory);
      renderCardsByCategory();
    });
  });
}

// ===== 以下暫時保留供尚未串接後端的競標模式（listProducts.js）使用 =====
function loadStoredCards() {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed)
      ? parsed.map((card, idx) => ({
          ...card,
          id: card.id || `prod_${idx}_${Date.now()}`,
          tags: normalizeCardTags(card),
        }))
      : [];
  } catch {
    return [];
  }
}

function saveStoredCards(cards) {
  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(cards));
  } catch (e) {
    console.warn("無法將商品暫存至 sessionStorage：", e);
  }
}

function addCards(productData) {
  const tags = normalizeCardTags(productData);
  const id = productData.id || `prod_${Date.now()}_${Math.random().toString(36).substring(2, 7)}`;
  const normalizedProduct = { ...productData, id, tags };

  const stored = loadStoredCards();
  stored.push(normalizedProduct);
  saveStoredCards(stored);

  const currentCategory = sessionStorage.getItem(CURRENT_CATEGORY) || DEFAULT_CATEGORY;
  if (currentCategory === DEFAULT_CATEGORY || tags.includes(currentCategory)) {
    renderCardToDOM(normalizedProduct);
  }
}

/**
 * 首頁商品列表初始化：設定預設分類、同步側邊欄高亮、綁定事件並首次載入商品。
 */
function initCardsList() {
  if (sessionStorage.getItem(CURRENT_CATEGORY) === null) {
    sessionStorage.setItem(CURRENT_CATEGORY, DEFAULT_CATEGORY);
  }
  const currentCategory = sessionStorage.getItem(CURRENT_CATEGORY) || DEFAULT_CATEGORY;
  syncSidebarActiveState(currentCategory);
  bindSidebarLinks();
  renderCardsByCategory();
}

/**
 * 將競標結標時間字串格式化成較易閱讀的顯示文字。
 */
function formatDateTime(rawTime) {
  if (!rawTime) return "";
  return rawTime.replace(/-/g, "/").replace("T", "-");
}

window.addEventListener("DOMContentLoaded", initCardsList);

export { addCards };
