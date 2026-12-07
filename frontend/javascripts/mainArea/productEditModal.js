import { updateProduct } from "../product/productApi.js";
import { normalizeCardTags, normalizeShipping } from "../product/productFormat.js";
import { uploadProductImage } from "../product/productImageUpload.js";

let currentEditingProduct = null;

/**
 * 開啟編輯商品 Modal 並依傳入的商品物件預填欄位（目前僅支援編輯直購商品）。
 */
export function openEditModal(product) {
  if (!product) return;

  if (product.status === "sold") {
    alert("已售出商品無法編輯！");
    return;
  }

  if (product.type !== "direct") {
    alert("目前僅支援編輯直購商品！");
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
  const tagsError = document.getElementById("edit-tags-error");

  if (idInput) idInput.value = product.id;
  if (nameInput) nameInput.value = product.name || "";
  if (imageInput) imageInput.value = "";
  if (descInput) descInput.value = product.desc || "";
  if (tagsError) tagsError.hidden = true;

  const currentTags = normalizeCardTags(product);
  document.querySelectorAll('input[name="editProdTags"]').forEach((cb) => {
    cb.checked = currentTags.includes(cb.value);
  });

  const currentShippings = normalizeShipping(product.shipping);
  document.querySelectorAll(".edit-prod-shipping-cb").forEach((cb) => {
    cb.checked = currentShippings.includes(cb.value);
  });

  if (priceLabel) priceLabel.textContent = "直購價格 (NT$)";
  if (priceInput) priceInput.value = product.price ?? 0;
  if (qtyContainer) qtyContainer.hidden = false;
  if (qtyInput) qtyInput.value = product.quantity ?? 1;

  const modalEl = document.getElementById("editProductModal");
  if (modalEl && window.bootstrap) {
    const modal = window.bootstrap.Modal.getOrCreateInstance(modalEl);
    modal.show();
  }
}

/**
 * 綁定編輯商品表單的驗證、換圖上傳與 PUT /api/products/{id} 送出流程。
 */
export function initProductEditModal({ onUpdated } = {}) {
  const form = document.getElementById("edit-product-form");
  if (!form) return;

  const tagsError = document.getElementById("edit-tags-error");
  document.querySelectorAll('input[name="editProdTags"]').forEach((cb) => {
    cb.addEventListener("change", () => {
      if (tagsError) tagsError.hidden = true;
    });
  });

  const submitButton = form.querySelector('button[type="submit"]');
  let isSubmitting = false;

  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    if (isSubmitting || !currentEditingProduct) return;

    const nameInput = document.getElementById("edit-prod-name");
    const imageInput = document.getElementById("edit-prod-image");
    const priceInput = document.getElementById("edit-prod-price");
    const qtyInput = document.getElementById("edit-prod-quantity");
    const descInput = document.getElementById("edit-prod-desc");

    const name = nameInput?.value.trim() || "";
    if (!name || name.length > 100) {
      alert("商品名稱不可為空白，且長度不可超過 100 字！");
      nameInput?.focus();
      return;
    }

    const checkedTags = Array.from(
      document.querySelectorAll('input[name="editProdTags"]:checked'),
    ).map((cb) => cb.value);
    if (checkedTags.length === 0) {
      if (tagsError) tagsError.hidden = false;
      return;
    }

    const price = Number(priceInput?.value);
    if (!Number.isInteger(price) || price < 0) {
      alert("價格必須為 0 以上的整數！");
      priceInput?.focus();
      return;
    }

    const quantity = Number(qtyInput?.value);
    if (!Number.isInteger(quantity) || quantity < 1) {
      alert("庫存數量必須為 1 以上的整數！");
      qtyInput?.focus();
      return;
    }

    const selectedShippings = Array.from(
      document.querySelectorAll(".edit-prod-shipping-cb:checked"),
    ).map((cb) => cb.value);
    if (selectedShippings.length === 0) {
      alert("請至少選擇一種運送方式！");
      return;
    }

    const desc = descInput?.value.trim() || "";
    if (desc.length > 2000) {
      alert("商品介紹不可超過 2000 字！");
      descInput?.focus();
      return;
    }

    const selectedFile = imageInput?.files?.[0] || null;

    isSubmitting = true;
    if (submitButton) {
      submitButton.disabled = true;
      submitButton.textContent = "儲存中…";
    }

    try {
      const payload = {
        name,
        desc,
        shipping: selectedShippings,
        tags: Array.from(new Set(checkedTags)),
        price,
        quantity,
      };

      if (selectedFile) {
        payload.image = await uploadProductImage(selectedFile);
      }

      const updated = await updateProduct(currentEditingProduct.id, payload);

      const modalEl = document.getElementById("editProductModal");
      if (modalEl && window.bootstrap) {
        const modal = window.bootstrap.Modal.getInstance(modalEl);
        if (modal) modal.hide();
      }

      currentEditingProduct = null;
      if (typeof onUpdated === "function") {
        onUpdated(updated);
      }
      alert("商品更新成功！");
    } catch (error) {
      if (error?.status === 401) {
        alert("請先登入後再編輯商品。");
        window.location.assign("./login.html");
        return;
      }
      const message =
        error instanceof TypeError
          ? "無法連線至伺服器，請確認 Spring Boot 後端仍在執行。"
          : error.message || "更新商品失敗，請稍後再試。";
      alert(message);
    } finally {
      isSubmitting = false;
      if (submitButton) {
        submitButton.disabled = false;
        submitButton.textContent = "儲存變更";
      }
    }
  });
}
