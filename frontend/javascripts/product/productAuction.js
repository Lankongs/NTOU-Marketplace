import { restrictNew } from '../auth/trading.js';
import { renderAward } from './awardCheckout.js';
import { placeBid } from "./productApi.js";
import { formatDateTime, normalizeProduct } from "./productFormat.js";

let isSubmittingBid = false;
let serverOffsetMs = 0;
let auctionCountdownTimer = null;
let auctionSettlementTimer = null;
let settlementRetryCount = 0;
let auctionEventSource = null;
let subscribedProductId = null;
let activeAuctionProduct = null;
let activeAuctionCallbacks = null;
const MAX_SETTLEMENT_RETRIES = 2;

export function clearAuctionTimers() {
  if (auctionCountdownTimer !== null) {
    clearInterval(auctionCountdownTimer);
    auctionCountdownTimer = null;
  }
  if (auctionSettlementTimer !== null) {
    clearTimeout(auctionSettlementTimer);
    auctionSettlementTimer = null;
  }
}

export function closeAuctionStream() {
  if (auctionEventSource !== null) {
    auctionEventSource.close();
    auctionEventSource = null;
  }
  subscribedProductId = null;
}

export function cleanupAuction() {
  clearAuctionTimers();
  closeAuctionStream();
  activeAuctionProduct = null;
  activeAuctionCallbacks = null;
}

export function syncServerClock(serverTime) {
  if (!serverTime) return;
  const parsed = Date.parse(serverTime);
  if (!Number.isNaN(parsed)) {
    serverOffsetMs = parsed - Date.now();
  }
}

function getServerNowMs() {
  return Date.now() + serverOffsetMs;
}

function formatRemainingTime(remainingMs) {
  const totalSeconds = Math.max(0, Math.ceil(remainingMs / 1000));
  const days = Math.floor(totalSeconds / 86400);
  const hours = Math.floor((totalSeconds % 86400) / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  const hh = String(hours).padStart(2, "0");
  const mm = String(minutes).padStart(2, "0");
  const ss = String(seconds).padStart(2, "0");
  return days > 0 ? `${days} 天 ${hh}:${mm}:${ss}` : `${hh}:${mm}:${ss}`;
}

function parseStreamPayload(event) {
  try {
    return JSON.parse(event.data);
  } catch {
    return null;
  }
}

function applyStreamPriceUpdate(data) {
  if (!activeAuctionProduct || !data) return;
  if (typeof data.currentPrice === "number") {
    activeAuctionProduct.currentPrice = data.currentPrice;
    const auctionPriceEl = document.getElementById("auction-price-val");
    if (auctionPriceEl) auctionPriceEl.textContent = data.currentPrice;

    const bidInput = document.getElementById("input-bid-amount");
    const bidIncrement = Math.max(1, Number(activeAuctionProduct.bidIncrement || 1));
    const minValid = data.currentPrice + bidIncrement;
    if (bidInput) {
      bidInput.min = minValid;
      bidInput.step = bidIncrement;
      bidInput.placeholder = `最低出價 NT$ ${minValid}`;
    }
  }
  if (typeof data.bidCount === "number") {
    activeAuctionProduct.bidCount = data.bidCount;
  }
}

function subscribeAuctionStream(productId) {
  if (!productId || typeof EventSource === "undefined") return;
  if (
    auctionEventSource !== null &&
    subscribedProductId === productId &&
    auctionEventSource.readyState !== EventSource.CLOSED
  ) {
    return;
  }

  closeAuctionStream();
  subscribedProductId = productId;
  const source = new EventSource(`/api/products/${encodeURIComponent(productId)}/stream`);
  auctionEventSource = source;

  source.addEventListener("init", (event) => {
    const data = parseStreamPayload(event);
    if (!data) return;
    syncServerClock(data.serverTime);
    if (data.status === "sold" || data.status === "delisted") {
      closeAuctionStream();
      activeAuctionCallbacks?.onRefreshProduct?.(productId);
      return;
    }
    const currentPrice = Number(
      activeAuctionProduct?.currentPrice ?? activeAuctionProduct?.startPrice ?? 0,
    );
    if (typeof data.currentPrice === "number" && data.currentPrice > currentPrice) {
      applyStreamPriceUpdate(data);
    }
  });

  source.addEventListener("bid", (event) => {
    const data = parseStreamPayload(event);
    if (!data || !activeAuctionProduct) return;
    syncServerClock(data.serverTime);
    const previousBidCount = Number(activeAuctionProduct.bidCount ?? 0);
    const wasHighestBidder = Boolean(activeAuctionProduct.isHighestBidder);
    applyStreamPriceUpdate(data);

    // 若自己原本為最高出價者且被他人超價，重新抓取個人詳情以解鎖出價按鈕
    if (
      wasHighestBidder &&
      !isSubmittingBid &&
      typeof data.bidCount === "number" &&
      data.bidCount > previousBidCount
    ) {
      activeAuctionCallbacks?.onRefreshProduct?.(activeAuctionProduct.id);
    }
  });

  source.addEventListener("updated", (event) => {
    const data = parseStreamPayload(event);
    if (!data || !activeAuctionProduct) return;
    if (data.serverTime) syncServerClock(data.serverTime);
    if (typeof data.name === "string") activeAuctionProduct.name = data.name;
    if (typeof data.desc === "string") activeAuctionProduct.desc = data.desc;
    if (typeof data.image === "string") activeAuctionProduct.image = data.image;
    if (Array.isArray(data.shipping)) activeAuctionProduct.shipping = data.shipping;
    if (Array.isArray(data.tags)) activeAuctionProduct.tags = data.tags;
    activeAuctionCallbacks?.onBasicInfoUpdate?.(activeAuctionProduct);
  });

  source.addEventListener("ended", (event) => {
    const data = parseStreamPayload(event);
    if (data) syncServerClock(data.serverTime);
    closeAuctionStream();
    if (activeAuctionProduct) {
      activeAuctionCallbacks?.onRefreshProduct?.(activeAuctionProduct.id);
    }
  });
}

// 驗證並送出競標出價（串接後端 POST /api/products/{id}/bids）
async function validateAndSubmitBid(product, bidInput, submitBidBtn, callbacks) {
  if (isSubmittingBid) return;

  const bidIncrement = Math.max(1, Number(product.bidIncrement || 1));

  if (product.status === "sold" || product.status === "delisted") {
    alert("此商品已結標或已下架，無法繼續出價！");
    return;
  }

  if (product.endTime) {
    const endTimeMs = new Date(product.endTime).getTime();
    if (!isNaN(endTimeMs) && getServerNowMs() >= endTimeMs) {
      alert("此商品競標已截止，無法繼續出價！");
      return;
    }
  }

  const restrictedMinutes = Number(product.restrictedMinutes || 0);
  if (restrictedMinutes > 0 && product.endTime) {
    const endTimeMs = new Date(product.endTime).getTime();
    const remainingMs = endTimeMs - getServerNowMs();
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
    callbacks?.onRenderProduct?.(normalized);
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
      await callbacks?.onRefreshProduct?.(product.id);
    } else if (submitBidBtn && submitBidBtn.textContent === "出價中…") {
      submitBidBtn.disabled = false;
      submitBidBtn.textContent = "確認出價";
    }
  }
}

// 啟動對齊伺服器時間的倒數計時器；歸零後自動向後端觸發懶結算並刷新畫面
function startAuctionCountdown(product, auctionTimeEl, submitBidBtn, bidInput, callbacks) {
  if (!product.endTime || !auctionTimeEl) return;
  const endTimeMs = new Date(product.endTime).getTime();
  if (Number.isNaN(endTimeMs)) return;

  const formattedEndTime = formatDateTime(product.endTime);

  const handleExpired = () => {
    clearAuctionTimers();
    auctionTimeEl.textContent = `${formattedEndTime}（結標結算中…）`;
    if (submitBidBtn) {
      submitBidBtn.disabled = true;
      submitBidBtn.textContent = "結標結算中…";
    }
    if (bidInput) {
      bidInput.disabled = true;
      bidInput.placeholder = "競標已結束";
    }

    if (settlementRetryCount >= MAX_SETTLEMENT_RETRIES) {
      auctionTimeEl.textContent = `${formattedEndTime}（已結束）`;
      if (submitBidBtn) submitBidBtn.textContent = "競標已結束";
      return;
    }

    settlementRetryCount += 1;
    // 稍微延遲 400ms 再請求，確保伺服器時鐘已確實越過 endTime 並觸發懶結算
    auctionSettlementTimer = setTimeout(() => {
      auctionSettlementTimer = null;
      callbacks?.onRefreshProduct?.(product.id);
    }, 400);
  };

  const tick = () => {
    const remainingMs = endTimeMs - getServerNowMs();
    if (remainingMs <= 0) {
      handleExpired();
      return;
    }
    auctionTimeEl.textContent = `${formattedEndTime}（剩餘 ${formatRemainingTime(remainingMs)}）`;
  };

  tick();
  if (endTimeMs - getServerNowMs() > 0) {
    auctionCountdownTimer = setInterval(tick, 1000);
  }
}

// 渲染競標模式區塊
export function renderAuctionSection(product, callbacks = {}) {
  activeAuctionProduct = product;
  activeAuctionCallbacks = callbacks;

  const typeBadgeEl = document.getElementById("detail-type-badge");
  const directSection = document.getElementById("direct-trade-section");
  const auctionSection = document.getElementById("auction-trade-section");

  const isSold = product.status === "sold";
  const isDelisted = product.status === "delisted";
  const endTimeMs = product.endTime ? new Date(product.endTime).getTime() : NaN;
  const isTimeUp = !Number.isNaN(endTimeMs) && endTimeMs <= getServerNowMs();
  const isAuctionEnded = isSold || isDelisted || isTimeUp;

  if (isSold || isDelisted) {
    settlementRetryCount = 0;
  }

  if (typeBadgeEl) {
    const badgeColor = isSold ? "bg-dark" : isDelisted ? "bg-secondary" : "bg-danger";
    const statusText = isSold ? "競標 (已售出)" : isDelisted ? "競標 (已結標)" : "競標";
    typeBadgeEl.className = `position-absolute top-0 start-0 m-3 badge ${badgeColor} fs-6 z-1`;
    typeBadgeEl.textContent = statusText;
  }
  if (directSection) directSection.hidden = true;
  if (auctionSection) auctionSection.hidden = false;
  renderAward(auctionSection, product);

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
    closeAuctionStream();
    if (submitBidBtn) {
      submitBidBtn.disabled = true;
      submitBidBtn.textContent = isSold ? "已結標售出" : "競標已結束";
    }
    if (bidInput) {
      bidInput.disabled = true;
    }
    // 若後端回傳仍為 selling 但對時已到期，補問一次觸發懶結算
    if (!isSold && !isDelisted && isTimeUp) {
      startAuctionCountdown(product, auctionTimeEl, submitBidBtn, bidInput, callbacks);
    }
  } else {
    settlementRetryCount = 0;
    if (submitBidBtn) {
      submitBidBtn.disabled = Boolean(product.isHighestBidder);
      submitBidBtn.textContent = product.isHighestBidder ? "目前最高出價" : "確認出價";
    }
    if (bidInput) {
      bidInput.disabled = Boolean(product.isHighestBidder);
    }
    startAuctionCountdown(product, auctionTimeEl, submitBidBtn, bidInput, callbacks);
    restrictNew(submitBidBtn);
    subscribeAuctionStream(product.id);
  }

  if (submitBidBtn && bidInput) {
    submitBidBtn.onclick = () =>
      validateAndSubmitBid(product, bidInput, submitBidBtn, callbacks);
  }
}
