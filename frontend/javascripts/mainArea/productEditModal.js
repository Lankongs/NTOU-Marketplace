import { normalizeShipping } from "../product/productFormat.js";

let currentEditingProduct = null;

/**
 * 開啟編輯商品 Modal 並依傳入的商品物件預填欄位。
 */
export function openEditModal(product) {
  if (!product) return;

  if (product.status === "sold") {
    alert("已售出商品無法編輯！");
    return;
  }

  currentEditingProduct = product;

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

/**
 * 綁定編輯商品表單的送出事件。
 * TODO：待下一步串接後端編輯商品 API 與 productImageUpload.js 換圖流程。
 */
export function initProductEditModal({ onUpdated } = {}) {
  const form = document.getElementById("edit-product-form");
  if (!form) return;

  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    if (!currentEditingProduct) return;

    const selectedShippings = Array.from(
      document.querySelectorAll(".edit-prod-shipping-cb:checked"),
    ).map((cb) => cb.value);

    if (selectedShippings.length === 0) {
      alert("請至少選擇一種運送方式！");
      return;
    }

    // 預留 onUpdated 回呼，待串接編輯 API 成功後通知商品列表刷新
    void onUpdated;
    alert("商品編輯 API 尚未串接，待下一步整合後端更新功能。");
  });
}
