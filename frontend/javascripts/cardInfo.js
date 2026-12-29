import { api, post } from "./auth/api.js";
import { setupTrackButtons } from "./product/productTracking.js";
import { fetchProductById } from "./product/productApi.js";
import { formatDateTime, isSafeImageUrl, normalizeProduct } from "./product/productFormat.js";
import { cleanupDirect, renderDirectSection } from "./product/productDirect.js";
import {
  cleanupAuction,
  clearAuctionTimers,
  renderAuctionSection,
  syncServerClock,
} from "./product/productAuction.js";
import { setRegionLoading } from "./loading/index.js";

/**
 * 顯示查無商品或載入失敗的提示區塊，並隱藏商品詳情區。
 */
function showLoadFailure(
  title = "查無此商品資訊",
  description = "該商品可能不存在、已下架或網址缺少商品編號。",
) {
  const notFoundEl = document.getElementById("product-not-found");
  const detailEl = document.getElementById("product-detail-area");
  const skeletonEl = document.getElementById("product-detail-skeleton");

  if (skeletonEl) skeletonEl.hidden = true;
  if (detailEl) detailEl.hidden = true;
  if (notFoundEl) {
    const heading = notFoundEl.querySelector("h4");
    const desc = notFoundEl.querySelector("p");
    if (heading) heading.textContent = title;
    if (desc) desc.textContent = description;
    notFoundEl.hidden = false;
  }
}

/**
 * 依網址上的 ?id= 參數向後端查詢最新單筆商品資料（GET /api/products/{id}）。
 */
async function loadProduct() {
  const params = new URLSearchParams(window.location.search);
  const productId = params.get("id")?.trim();
  if (!productId) {
    showLoadFailure();
    return null;
  }

  const archive = params.get("archive");
  const history = async () => {
    const path = "/api/product-history/" + encodeURIComponent(productId) +
      (archive ? "?archiveId=" + encodeURIComponent(archive) : "");
    return normalizeProduct({ ...await api(path, { cache: "no-store" }), readOnly: true });
  };
  if (archive || params.has("history")) return history();
  let detail;
  try {
    detail = await fetchProductById(productId);
  } catch (error) {
    if (error.status === 404) return history().catch(() => { throw error; });
    throw error;
  }
  if (detail.status === "delisted") return history();
  const section = document.getElementById("auction-trade-section");
  if (section && !section.querySelector("[data-report]")) {
    const link = document.createElement("a");
    link.dataset.report = "auction";
    link.className = "btn btn-sm btn-outline-danger my-2";
    link.href = "./myReports.html?productId=" + encodeURIComponent(productId);
    link.textContent = "舉報競標交易";
    section.append(link);
  }
  return normalizeProduct(detail);
}

// 渲染商品基本資訊（名稱、照片、分類標籤、運送方式、描述）
function renderBasicInfo(product) {
  const seller = document.getElementById("detail-seller");
  if (seller && product.sellerName) seller.textContent = product.sellerName;
  const contact = document.getElementById("contact-seller");
  if (contact) {
    contact.hidden = product.readOnly || !product.id || product.ownedByRequester === true;
    if (product.id) contact.href = "./messages.html?productId=" + encodeURIComponent(product.id);
  }
  document.title = `${product.name || "商品詳細資訊"} - 商品詳細資訊`;
  const nameEl = document.getElementById("detail-name");
  if (nameEl) nameEl.textContent = product.name || "未命名商品";

  const imgEl = document.getElementById("detail-image");
  const noImgEl = document.getElementById("detail-no-image");
  if (isSafeImageUrl(product.image)) {
    if (imgEl) {
      imgEl.onerror = () => {
        imgEl.hidden = true;
        if (noImgEl) noImgEl.hidden = false;
      };
      imgEl.src = product.image.trim();
      imgEl.alt = product.name || "商品照片";
      imgEl.hidden = false;
    }
    if (noImgEl) noImgEl.hidden = true;
  } else {
    if (imgEl) {
      imgEl.removeAttribute("src");
      imgEl.hidden = true;
    }
    if (noImgEl) noImgEl.hidden = false;
  }

  // 商品清單仍使用封面，只有詳情頁顯示其他照片。
  document.getElementById("detail-gallery")?.remove();
  if (imgEl && product.additionalImages?.length) {
    const gallery = document.createElement("div");
    gallery.id = "detail-gallery";
    gallery.className = "d-flex flex-wrap gap-2 mt-2";
    for (const url of [product.image, ...product.additionalImages].filter(isSafeImageUrl)) {
      const button = document.createElement("button");
      button.type = "button";
      button.className = "btn btn-outline-secondary p-1";
      const thumb = document.createElement("img");
      thumb.src = url;
      thumb.alt = "查看商品照片 " + (gallery.children.length + 1);
      thumb.width = thumb.height = 56;
      thumb.style.objectFit = "contain";
      button.append(thumb);
      button.onclick = () => {
        imgEl.src = url;
        imgEl.hidden = false;
        if (noImgEl) noImgEl.hidden = true;
      };
      gallery.append(button);
    }
    imgEl.parentElement.after(gallery);
  }

  const tagsContainer = document.getElementById("detail-tags");
  if (tagsContainer) {
    tagsContainer.replaceChildren();
    const tags = Array.isArray(product.tags) && product.tags.length > 0 ? product.tags : [];
    tags.forEach((tag) => {
      const span = document.createElement("span");
      span.className = "badge bg-secondary-subtle text-secondary-emphasis me-1 fs-6";
      span.textContent = tag;
      tagsContainer.appendChild(span);
    });
  }

  const shippingEl = document.getElementById("detail-shipping");
  if (shippingEl) {
    shippingEl.replaceChildren();
    const shippingList =
      Array.isArray(product.shipping) && product.shipping.length > 0
        ? product.shipping
        : ["未指定"];
    shippingList.forEach((ship) => {
      const badge = document.createElement("span");
      badge.className = "badge bg-white text-dark border px-2 py-1 fs-6";
      badge.textContent = ship;
      shippingEl.appendChild(badge);
    });
  }

  const descEl = document.getElementById("detail-desc");
  if (descEl) {
    descEl.textContent = product.desc ? product.desc.trim() : "無描述。";
  }
}

// 重新向後端抓取目前商品最新狀態並刷新畫面（例如遇到 409 競價衝突或倒數歸零時）
async function refreshProductDetails(productId) {
  try {
    const latest = await fetchProductById(productId);
    renderProductDetails(normalizeProduct(latest));
  } catch (error) {
    if (error?.status === 404) {
      showLoadFailure("查無此商品資訊", "該商品可能不存在或已下架。");
    }
  }
}

// 渲染商品詳細頁主流程
function renderProductDetails(product) {
  if (!product || product.type !== "auction") {
    cleanupAuction();
  } else {
    clearAuctionTimers();
  }
  if (!product || product.type !== "direct") {
    cleanupDirect();
  }
  const notFoundEl = document.getElementById("product-not-found");
  const detailEl = document.getElementById("product-detail-area");
  const skeletonEl = document.getElementById("product-detail-skeleton");

  if (!product) {
    showLoadFailure();
    return;
  }

  syncServerClock(product.serverTime);

  if (notFoundEl) notFoundEl.hidden = true;
  setRegionLoading({ skeletonEl, contentEl: detailEl, loading: false });

  renderBasicInfo(product);
  document.dispatchEvent(new CustomEvent("review-product", { detail: product }));

  if (product.type === "direct") {
    renderDirectSection(product, {
      onRenderProduct: renderProductDetails,
      onRefreshProduct: refreshProductDetails,
      onBasicInfoUpdate: renderBasicInfo,
    });
  } else if (product.type === "auction") {
    renderAuctionSection(product, {
      onRenderProduct: renderProductDetails,
      onRefreshProduct: refreshProductDetails,
      onBasicInfoUpdate: renderBasicInfo,
    });
  }

  document.getElementById("winner-checkout-row")?.remove();
  if (product.type === "auction" && product.status === "sold" && product.isHighestBidder && !product.auctionOrdered) {
    const btn = document.createElement("button");
    btn.id = "winner-checkout";
    btn.className = "btn btn-primary flex-shrink-0 text-nowrap";
    btn.type = "button";
    btn.textContent = "前往下單";
    btn.setAttribute("aria-describedby", "winner-deadline");
    btn.onclick = () => window.location.assign("./checkout.html?auction=" + encodeURIComponent(product.id));
    const row = document.createElement("div");
    row.id = "winner-checkout-row";
    row.className = "d-flex flex-wrap align-items-center gap-2 column-gap-3 my-2";
    const reminder = document.createElement("div");
    reminder.id = "winner-deadline";
    reminder.className = "small lh-base";
    reminder.style.flex = "1 1 16rem";
    const deadline = document.createElement("strong");
    deadline.style.color = "#003153";
    deadline.textContent = "請於得標後 72 小時內下單";
    const detail = document.createElement("div");
    detail.className = "text-secondary";
    detail.textContent = "逾時將送交管理員確認，仍可補下單。";
    reminder.append(deadline, detail);
    row.append(btn, reminder);
    document.getElementById("product-seller-actions")?.after(row);
  }
  void setupTrackButtons(product.id);
}

async function init() {
  const backButtons = document.querySelectorAll("#back-button, #to-home");
  backButtons.forEach((btn) => {
    btn.addEventListener("click", () => {
      window.location.assign("./index.html");
    });
  });

  // 載入期間顯示骨架並隱藏預設佔位區塊，避免閃現 HTML 中的預設字樣
  const detailEl = document.getElementById("product-detail-area");
  const notFoundEl = document.getElementById("product-not-found");
  const skeletonEl = document.getElementById("product-detail-skeleton");
  setRegionLoading({ skeletonEl, contentEl: detailEl, loading: true });
  if (notFoundEl) notFoundEl.hidden = true;

  try {
    const product = await loadProduct();
    if (product) {
      if (product.readOnly) {
        renderBasicInfo(product);
        document.getElementById("product-seller-actions").remove();
        document.querySelectorAll(".trade-section").forEach(section => section.remove());
        const auction = product.type === "auction";
        document.getElementById("detail-type-badge").textContent = auction ? "競標" : "直購";
        const info = document.getElementById("history-result");
        const amount = auction ? product.currentPrice : product.price;
        const parts = ["唯讀紀錄", product.result];
        if (amount != null) parts.push("NT$ " + amount.toLocaleString("zh-TW"));
        if (product.startTime) parts.push("開始時間 " + formatDateTime(product.startTime));
        if (product.endTime) parts.push("原訂結標 " + formatDateTime(product.endTime));
        info.textContent = parts.join(" · ");
        info.hidden = false;
        setRegionLoading({ skeletonEl, contentEl: detailEl, loading: false });
        return;
      }
      renderProductDetails(product);
      // 僅記錄首次載入，不因競標更新而重複寫入。
      void post("/api/me/history/products/" + encodeURIComponent(product.id)).catch((error) => {
        if (error.status !== 401) console.warn("無法儲存瀏覽紀錄", error);
      });
    }
  } catch (error) {
    if (error?.status === 404) {
      showLoadFailure("查無此商品資訊", "該商品可能不存在或已下架。");
    } else if (error instanceof TypeError) {
      showLoadFailure("無法連線至伺服器", "請確認 Spring Boot 後端仍在執行後重試。");
    } else {
      showLoadFailure("載入商品失敗", error?.message || "請稍後重新整理再試。");
    }
  }
}

function cleanupStreams() {
  cleanupAuction();
  cleanupDirect();
}

window.addEventListener("pagehide", cleanupStreams);
window.addEventListener("DOMContentLoaded", init);
