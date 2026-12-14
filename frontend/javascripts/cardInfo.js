import { post } from "./auth/api.js";
import { fetchProductById, placeBid } from "./product/productApi.js";
import {
  formatDateTime,
  isSafeImageUrl,
  normalizeProduct,
} from "./product/productFormat.js";

let isSubmittingBid = false;

/**
 * 顯示查無商品或載入失敗的提示區塊，並隱藏商品詳情區。
 */
function showLoadFailure(
  title = "查無此商品資訊",
  description = "該商品可能不存在、已下架或網址缺少商品編號。",
) {
  const notFoundEl = document.getElementById("product-not-found");
  const detailEl = document.getElementById("product-detail-area");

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

  const detail = await fetchProductById(productId);
  return normalizeProduct(detail);
}

// 設計購買數量加減按鈕及其數量區塊
function setupQuantityController(maxQuantity) {
  const minusBtn = document.getElementById("btn-qty-minus");
  const plusBtn = document.getElementById("btn-qty-plus");
  const qtyInput = document.getElementById("input-qty");
  if (!minusBtn || !plusBtn || !qtyInput) return;

  const rawMax = Number(maxQuantity);
  const max = Math.max(0, Number.isFinite(rawMax) ? rawMax : 1);

  if (max === 0) {
    qtyInput.value = 0;
    qtyInput.disabled = true;
    minusBtn.disabled = true;
    plusBtn.disabled = true;
    return;
  }

  qtyInput.disabled = false;
  qtyInput.readOnly = false;
  qtyInput.min = 1;
  qtyInput.max = max;

  let current = Math.min(max, Math.max(1, Number(qtyInput.value) || 1));
  qtyInput.value = current;

  const updateButtonStates = () => {
    minusBtn.disabled = current <= 1;
    plusBtn.disabled = current >= max;
  };

  updateButtonStates();

  qtyInput.oninput = () => {
    const val = qtyInput.value.trim();
    if (val === "") {
      minusBtn.disabled = true;
      plusBtn.disabled = false;
      return;
    }
    let num = Math.floor(Number(val));
    if (isNaN(num)) num = 1;

    if (num > max) {
      num = max;
      qtyInput.value = max;
    }
    current = num;
    updateButtonStates();
  };

  const finalizeValue = () => {
    let num = Math.floor(Number(qtyInput.value));
    if (isNaN(num) || num < 1) {
      num = 1;
    } else if (num > max) {
      num = max;
    }
    current = num;
    qtyInput.value = current;
    updateButtonStates();
  };

  qtyInput.onblur = finalizeValue;
  qtyInput.onchange = finalizeValue;

  minusBtn.onclick = () => {
    let num = Math.floor(Number(qtyInput.value)) || current;
    if (num > 1) {
      current = num - 1;
      qtyInput.value = current;
      updateButtonStates();
    }
  };

  plusBtn.onclick = () => {
    let num = Math.floor(Number(qtyInput.value)) || current;
    if (num < max) {
      current = num + 1;
      qtyInput.value = current;
      updateButtonStates();
    }
  };
}

// ===== 直購商品：加入購物車 =====

async function handleAddToCart(product, button) {
  if (button.dataset.cartBusy === "true") return;

  button.dataset.cartBusy = "true";
  button.disabled = true;

  try {
    const input = document.getElementById("input-qty");
    const quantity = Number(input?.value ?? 1);

    if (!Number.isInteger(quantity) || quantity < 1) {
      throw new Error("請輸入有效的購買數量");
    }

    // 呼叫後端購物車 API
    await post("/api/cart/items", {
      productId: product.id,
      quantity: quantity
    });

    alert(`已將 ${quantity} 件「${product.name}」加入購物車！`);

  } catch (error) {
    if (error.status === 401) {
      alert("請先登入後再加入購物車");
      window.location.assign("./login.html");
      return;
    }

    alert("錯誤：" + (error.message || "加入購物車失敗"));

  } finally {
    button.dataset.cartBusy = "false";

    button.disabled =
      product.type !== "direct" ||
      product.status !== "selling" ||
      Number(product.quantity) <= 0;
  }
}


// 暫無後端功能：追蹤商品按鈕切換
function setupTrackButtons() {
  const trackButtons = document.querySelectorAll(".btn-track");
  trackButtons.forEach((btn) => {
    btn.onclick = () => {
      const icon = btn.querySelector("i");
      const text = btn.querySelector(".track-text");
      const isTracked = icon.classList.contains("bi-heart-fill");

      if (isTracked) {
        icon.className = "bi bi-heart me-1";
        text.textContent = "追蹤商品";
        btn.classList.remove("border-danger", "text-danger");
      } else {
        icon.className = "bi bi-heart-fill text-danger me-1";
        text.textContent = "已追蹤商品";
        btn.classList.add("border-danger", "text-danger");
      }
    };
  });
}

// 渲染商品基本資訊（名稱、照片、分類標籤、運送方式、描述）
function renderBasicInfo(product) {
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

// 渲染直購模式區塊
function renderDirectSection(product) {
  const typeBadgeEl = document.getElementById("detail-type-badge");
  const directSection = document.getElementById("direct-trade-section");
  const auctionSection = document.getElementById("auction-trade-section");

  const isSold = product.status === "sold" || Number(product.quantity) <= 0;
  const isDelisted = product.status === "delisted";
  const available =
    !isSold && !isDelisted && (product.status === "selling" || product.status === "active");

  if (typeBadgeEl) {
    const badgeColor = isSold ? "bg-dark" : isDelisted ? "bg-secondary" : "bg-success";
    const statusText = isSold ? "直購 (已售完)" : isDelisted ? "直購 (已下架)" : "直購";
    typeBadgeEl.className = `position-absolute top-0 start-0 m-3 badge ${badgeColor} fs-6 z-1`;
    typeBadgeEl.textContent = statusText;
  }
  if (directSection) directSection.hidden = false;
  if (auctionSection) auctionSection.hidden = true;

  const priceValEl = document.getElementById("direct-price-val");
  const qtyValEl = document.getElementById("direct-quantity-val");
  if (priceValEl) priceValEl.textContent = product.price ?? 0;
  if (qtyValEl) qtyValEl.textContent = product.quantity ?? 0;

  setupQuantityController(product.quantity ?? 1);

  const addCartBtn = document.getElementById("btn-add-cart");
  if (addCartBtn) {
    addCartBtn.disabled = !available;
    if (isSold) {
      addCartBtn.textContent = "已售完";
    } else if (isDelisted) {
      addCartBtn.textContent = "商品已下架";
    } else {
      addCartBtn.textContent = "加入購物車";
    }
    addCartBtn.onclick = () => handleAddToCart(product, addCartBtn);
  }
}

// 重新向後端抓取目前商品最新狀態並刷新畫面（例如遇到 409 競價衝突時）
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

// 驗證並送出競標出價（串接後端 POST /api/products/{id}/bids）
async function validateAndSubmitBid(product, bidInput, submitBidBtn) {
  if (isSubmittingBid) return;

  const bidIncrement = Math.max(1, Number(product.bidIncrement || 1));

  if (product.status === "sold" || product.status === "delisted") {
    alert("此商品已結標或已下架，無法繼續出價！");
    return;
  }

  if (product.endTime) {
    const endTimeMs = new Date(product.endTime).getTime();
    if (!isNaN(endTimeMs) && Date.now() >= endTimeMs) {
      alert("此商品競標已截止，無法繼續出價！");
      return;
    }
  }

  const restrictedMinutes = Number(product.restrictedMinutes || 0);
  if (restrictedMinutes > 0 && product.endTime) {
    const endTimeMs = new Date(product.endTime).getTime();
    const remainingMs = endTimeMs - Date.now();
    const restrictedMs = restrictedMinutes * 60 * 1000;
    if (remainingMs > 0 && remainingMs <= restrictedMs && !product.hasParticipated) {
      alert(
        `已進入結標前 ${restrictedMinutes} 分鐘壓哨階段，僅限先前有出價紀錄者可繼續出價！`,
      );
      return;
    }
  }

  const amount = Number(bidInput.value);
  if (!Number.isInteger(amount) || amount <= 0) {
    alert("請輸入有效的正整數出價金額！");
    bidInput.focus();
    return;
  }

  const activePrice = Number(product.currentPrice ?? product.startPrice ?? 0);
  if (amount <= activePrice) {
    alert(`出價金額不可小於或等於目前價格 NT$ ${activePrice}！`);
    bidInput.focus();
    return;
  }

  if (amount < activePrice + bidIncrement) {
    alert(
      `出價增額不足！每標最低增額為 NT$ ${bidIncrement}，最低出價需達 NT$ ${activePrice + bidIncrement}！`,
    );
    bidInput.focus();
    return;
  }

  isSubmittingBid = true;
  if (submitBidBtn) {
    submitBidBtn.disabled = true;
    submitBidBtn.textContent = "出價中…";
  }

  let redirected = false;
  let shouldRefresh = false;
  try {
    const updated = await placeBid(product.id, amount);
    const normalized = normalizeProduct(updated);
    bidInput.value = "";
    renderProductDetails(normalized);
    alert(`成功出價 NT$ ${normalized.currentPrice ?? amount}！`);
  } catch (error) {
    if (error?.status === 401) {
      redirected = true;
      alert("請先登入後再出價。");
      window.location.assign("./login.html");
      return;
    }
    if (error?.status === 409) {
      alert(error.message || "競標狀態或價格已更新，將重新載入最新資訊。");
      shouldRefresh = true;
    } else {
      const message =
        error instanceof TypeError
          ? "無法連線至伺服器，請確認 Spring Boot 後端仍在執行。"
          : error?.message || "出價失敗，請稍後再試。";
      alert(message);
    }
  } finally {
    isSubmittingBid = false;
    if (redirected) return;
    if (shouldRefresh) {
      await refreshProductDetails(product.id);
    } else if (submitBidBtn && submitBidBtn.textContent === "出價中…") {
      submitBidBtn.disabled = false;
      submitBidBtn.textContent = "確認出價";
    }
  }
}

// 渲染競標模式區塊
function renderAuctionSection(product) {
  const typeBadgeEl = document.getElementById("detail-type-badge");
  const directSection = document.getElementById("direct-trade-section");
  const auctionSection = document.getElementById("auction-trade-section");

  const isSold = product.status === "sold";
  const isDelisted = product.status === "delisted";
  const isAuctionEnded =
    isSold ||
    isDelisted ||
    (product.endTime && new Date(product.endTime).getTime() <= Date.now());

  if (typeBadgeEl) {
    const badgeColor = isSold ? "bg-dark" : isDelisted ? "bg-secondary" : "bg-danger";
    const statusText = isSold ? "競標 (已售出)" : isDelisted ? "競標 (已結標)" : "競標";
    typeBadgeEl.className = `position-absolute top-0 start-0 m-3 badge ${badgeColor} fs-6 z-1`;
    typeBadgeEl.textContent = statusText;
  }
  if (directSection) directSection.hidden = true;
  if (auctionSection) auctionSection.hidden = false;

  const auctionPriceEl = document.getElementById("auction-price-val");
  const auctionTimeEl = document.getElementById("auction-time-val");
  const currentPrice = Number(product.currentPrice ?? product.startPrice ?? 0);
  const bidIncrement = Math.max(1, Number(product.bidIncrement || 1));

  if (auctionPriceEl) auctionPriceEl.textContent = currentPrice;
  if (auctionTimeEl) auctionTimeEl.textContent = formatDateTime(product.endTime);

  const submitBidBtn = document.getElementById("btn-submit-bid");
  const bidInput = document.getElementById("input-bid-amount");

  const updateBidInputPlaceholder = () => {
    const activePrice = Number(product.currentPrice ?? product.startPrice ?? 0);
    const minValid = activePrice + bidIncrement;
    if (bidInput) {
      bidInput.min = minValid;
      bidInput.step = bidIncrement;
      bidInput.placeholder = isAuctionEnded
        ? "競標已結束"
        : `最低出價 NT$ ${minValid}`;
    }
  };

  updateBidInputPlaceholder();

  if (isAuctionEnded) {
    if (submitBidBtn) {
      submitBidBtn.disabled = true;
      submitBidBtn.textContent = isSold ? "已結標售出" : "競標已結束";
    }
    if (bidInput) {
      bidInput.disabled = true;
    }
  } else {
    if (submitBidBtn) {
      submitBidBtn.disabled = Boolean(product.isHighestBidder);
      submitBidBtn.textContent = product.isHighestBidder ? "目前最高出價" : "確認出價";
    }
    if (bidInput) {
      bidInput.disabled = Boolean(product.isHighestBidder);
    }
  }

  if (submitBidBtn && bidInput) {
    submitBidBtn.onclick = () => validateAndSubmitBid(product, bidInput, submitBidBtn);
  }
}

// 渲染商品詳細頁主流程
function renderProductDetails(product) {
  const notFoundEl = document.getElementById("product-not-found");
  const detailEl = document.getElementById("product-detail-area");

  if (!product) {
    showLoadFailure();
    return;
  }

  if (notFoundEl) notFoundEl.hidden = true;
  if (detailEl) detailEl.hidden = false;

  renderBasicInfo(product);

  if (product.type === "direct") {
    renderDirectSection(product);
  } else if (product.type === "auction") {
    renderAuctionSection(product);
  }

  setupTrackButtons();
}

async function init() {
  const backButtons = document.querySelectorAll("#back-button, #to-home");
  backButtons.forEach((btn) => {
    btn.addEventListener("click", () => {
      window.location.assign("./index.html");
    });
  });

  // 載入期間先隱藏預設佔位區塊，避免閃現 HTML 中的預設字樣
  const detailEl = document.getElementById("product-detail-area");
  const notFoundEl = document.getElementById("product-not-found");
  if (detailEl) detailEl.hidden = true;
  if (notFoundEl) notFoundEl.hidden = true;

  try {
    const product = await loadProduct();
    if (product) {
      renderProductDetails(product);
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

window.addEventListener("DOMContentLoaded", init);
