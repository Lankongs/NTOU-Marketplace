import { restrictNew } from '../auth/trading.js';
import { post } from "../auth/api.js";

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

// 渲染直購模式區塊
export function renderDirectSection(product) {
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
    if (available) restrictNew(addCartBtn);
    addCartBtn.onclick = () => handleAddToCart(product, addCartBtn);
  }
}
