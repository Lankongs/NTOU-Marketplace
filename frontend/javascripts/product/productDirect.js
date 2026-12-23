import { restrictNew } from '../auth/trading.js';
import { post } from "../auth/api.js";

let directEventSource = null;
let subscribedDirectProductId = null;
let activeDirectProduct = null;
let activeDirectCallbacks = null;

export function closeDirectStream() {
  if (directEventSource !== null) {
    directEventSource.close();
    directEventSource = null;
  }
  subscribedDirectProductId = null;
}

export function cleanupDirect() {
  closeDirectStream();
  activeDirectProduct = null;
  activeDirectCallbacks = null;
}

function parseStreamPayload(event) {
  try {
    return JSON.parse(event.data);
  } catch {
    return null;
  }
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
      quantity,
    });

    alert(`已將 ${quantity} 件「${product.name}」加入購物車！`);
  } catch (error) {
    if (error?.status === 401) {
      alert("請先登入後再加入購物車");
      window.location.assign("./login.html");
      return;
    }

    alert("錯誤：" + (error?.message || "加入購物車失敗"));
  } finally {
    button.dataset.cartBusy = "false";
    button.disabled =
      product.type !== "direct" ||
      (product.status !== "selling" && product.status !== "active") ||
      Number(product.quantity) <= 0;
  }
}

// 依目前直購商品狀態更新價格、庫存、購買數量上限與按鈕
function updateDirectAvailabilityUI(product) {
  const typeBadgeEl = document.getElementById("detail-type-badge");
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

  const priceValEl = document.getElementById("direct-price-val");
  const qtyValEl = document.getElementById("direct-quantity-val");
  if (priceValEl) priceValEl.textContent = product.price ?? 0;
  if (qtyValEl) qtyValEl.textContent = product.quantity ?? 0;

  setupQuantityController(product.quantity ?? 0);

  const addCartBtn = document.getElementById("btn-add-cart");
  if (addCartBtn) {
    if (addCartBtn.dataset.cartBusy !== "true") {
      addCartBtn.disabled = !available;
    }
    if (isSold) {
      addCartBtn.textContent = "已售完";
    } else if (isDelisted) {
      addCartBtn.textContent = "商品已下架";
    } else {
      addCartBtn.textContent = "加入購物車";
    }
    if (available) restrictNew(addCartBtn);
  }

  return available;
}

function applyDirectBasicFields(product, data) {
  let changed = false;
  if (typeof data.name === "string" && data.name !== product.name) {
    product.name = data.name;
    changed = true;
  }
  if (typeof data.desc === "string" && data.desc !== product.desc) {
    product.desc = data.desc;
    changed = true;
  }
  if (typeof data.image === "string" && data.image !== product.image) {
    product.image = data.image;
    changed = true;
  }
  if (Array.isArray(data.shipping)) {
    product.shipping = data.shipping;
    changed = true;
  }
  if (Array.isArray(data.tags)) {
    product.tags = data.tags;
    changed = true;
  }
  return changed;
}

function applyDirectStockUpdate(data) {
  if (!activeDirectProduct || !data) return;
  const basicChanged = applyDirectBasicFields(activeDirectProduct, data);
  if (typeof data.quantity === "number") {
    activeDirectProduct.quantity = Math.max(0, data.quantity);
  }
  if (typeof data.price === "number") {
    activeDirectProduct.price = data.price;
  }
  if (typeof data.status === "string" && data.status) {
    activeDirectProduct.status = data.status;
  }
  if (basicChanged) {
    activeDirectCallbacks?.onBasicInfoUpdate?.(activeDirectProduct);
  }
  updateDirectAvailabilityUI(activeDirectProduct);
}

function subscribeDirectStream(productId) {
  if (!productId || typeof EventSource === "undefined") return;
  if (
    directEventSource !== null &&
    subscribedDirectProductId === productId &&
    directEventSource.readyState !== EventSource.CLOSED
  ) {
    return;
  }

  closeDirectStream();
  subscribedDirectProductId = productId;
  const source = new EventSource(`/api/products/${encodeURIComponent(productId)}/stream`);
  directEventSource = source;

  source.addEventListener("init", (event) => {
    const data = parseStreamPayload(event);
    if (!data || !activeDirectProduct) return;
    if (
      data.status === "sold" ||
      data.status === "delisted" ||
      (typeof data.quantity === "number" && data.quantity <= 0)
    ) {
      applyDirectStockUpdate(data);
      closeDirectStream();
      activeDirectCallbacks?.onRefreshProduct?.(productId);
      return;
    }
    if (
      (typeof data.quantity === "number" && data.quantity !== Number(activeDirectProduct.quantity)) ||
      (typeof data.price === "number" && data.price !== Number(activeDirectProduct.price)) ||
      (typeof data.name === "string" && data.name !== activeDirectProduct.name) ||
      (typeof data.desc === "string" && data.desc !== activeDirectProduct.desc) ||
      (typeof data.image === "string" && data.image !== activeDirectProduct.image)
    ) {
      applyDirectStockUpdate(data);
    }
  });

  source.addEventListener("stock", (event) => {
    const data = parseStreamPayload(event);
    if (!data || !activeDirectProduct) return;
    applyDirectStockUpdate(data);
  });

  source.addEventListener("ended", (event) => {
    const data = parseStreamPayload(event);
    if (data && activeDirectProduct) {
      applyDirectStockUpdate(data);
    }
    closeDirectStream();
    if (activeDirectProduct) {
      activeDirectCallbacks?.onRefreshProduct?.(activeDirectProduct.id);
    }
  });
}

// 渲染直購模式區塊
export function renderDirectSection(product, callbacks = {}) {
  activeDirectProduct = product;
  activeDirectCallbacks = callbacks;

  const directSection = document.getElementById("direct-trade-section");
  const auctionSection = document.getElementById("auction-trade-section");

  if (directSection) directSection.hidden = false;
  if (auctionSection) auctionSection.hidden = true;

  const available = updateDirectAvailabilityUI(product);

  const addCartBtn = document.getElementById("btn-add-cart");
  if (addCartBtn) {
    addCartBtn.onclick = () => handleAddToCart(product, addCartBtn);
  }

  if (available) {
    subscribeDirectStream(product.id);
  } else {
    closeDirectStream();
  }
}
