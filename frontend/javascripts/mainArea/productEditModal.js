import { updateProduct } from "../product/productApi.js";
import {
  FALLBACK_CATEGORIES,
  fetchProductCategories,
  renderCategoryCheckboxes,
} from "../product/productCategories.mjs";
import {
  formatDateTime,
  getCurrentLocalDateTimeString,
  normalizeCardTags,
  normalizeShipping,
} from "../product/productFormat.js";
import { uploadProductImage } from "../product/productImageUpload.js";

let currentEditingProduct = null;
let currentEditMode = "direct";
let loadedCategories = null;
let categoriesPromise = null;

function ensureCategoriesLoaded() {
  if (!categoriesPromise) {
    categoriesPromise = fetchProductCategories().then((categories) => {
      loadedCategories = categories;
      return categories;
    });
  }
  return categoriesPromise;
}

function toLocalDateTimeInputValue(rawTime) {
  if (!rawTime) return "";
  const date = new Date(rawTime);
  if (Number.isNaN(date.getTime())) return "";
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  const h = String(date.getHours()).padStart(2, "0");
  const min = String(date.getMinutes()).padStart(2, "0");
  return `${y}-${m}-${d}T${h}:${min}`;
}

function resolveEditMode(product) {
  if (product.type === "direct") return "direct";
  if (product.type === "auction") {
    return product.status === "delisted" ? "auction-delisted" : "auction-selling";
  }
  return null;
}

/**
 * 開啟編輯商品 Modal 並依商品類型與狀態（直購、競標中、流標）預填欄位。
 */
export function openEditModal(product) {
  if (!product) return;

  if (product.status === "sold") {
    alert("已售出商品無法編輯！");
    return;
  }

  const editMode = resolveEditMode(product);
  if (!editMode) {
    alert("不支援編輯此商品類型！");
    return;
  }

  if (product.type === "auction" && product.auctionHold) {
    alert("此競標商品目前遭停權暫停，無法編輯！");
    return;
  }

  if (editMode === "auction-selling") {
    const endTimeMs = product.endTime ? Date.parse(product.endTime) : NaN;
    if (product.auctionClosed || (!Number.isNaN(endTimeMs) && endTimeMs <= Date.now())) {
      alert("此競標商品已結束，無法編輯！");
      return;
    }
  }

  currentEditingProduct = product;
  currentEditMode = editMode;

  const idInput = document.getElementById("edit-prod-id");
  const nameInput = document.getElementById("edit-prod-name");
  const imageInput = document.getElementById("edit-prod-image");
  const priceContainer = document.getElementById("edit-prod-price-container");
  const priceInput = document.getElementById("edit-prod-price");
  const priceLabel = document.getElementById("edit-prod-price-label");
  const qtyInput = document.getElementById("edit-prod-quantity");
  const qtyContainer = document.getElementById("edit-prod-quantity-container");
  const auctionReadonlyContainer = document.getElementById("edit-auction-readonly-container");
  const auctionFieldsContainer = document.getElementById("edit-auction-fields-container");
  const startPriceInput = document.getElementById("edit-auction-start-price");
  const bidIncrementInput = document.getElementById("edit-auction-bid-increment");
  const endTimeInput = document.getElementById("edit-auction-end-time");
  const restrictedInput = document.getElementById("edit-auction-restricted-minutes");
  const descInput = document.getElementById("edit-prod-desc");
  const tagsError = document.getElementById("edit-tags-error");

  if (idInput) idInput.value = product.id;
  if (nameInput) nameInput.value = product.name || "";
  if (imageInput) imageInput.value = "";
  const clear = document.getElementById("clear-extra-images");
  if (clear) {
    clear.checked = clear.disabled = false;
    imageInput.onchange = () => {
      clear.disabled = !!imageInput.files.length;
      if (clear.disabled) clear.checked = false;
    };
  }
  if (descInput) descInput.value = product.desc || "";
  if (tagsError) tagsError.hidden = true;

  const currentTags = normalizeCardTags(product);
  const tagsGroup = document.getElementById("edit-prod-tags-group");
  if (tagsGroup) {
    renderCategoryCheckboxes(tagsGroup, loadedCategories || FALLBACK_CATEGORIES, {
      inputName: "editProdTags",
      idPrefix: "edit-prod-tag",
      selectedTags: currentTags,
      preserveUnknownSelected: true,
    });
    if (!loadedCategories) {
      ensureCategoriesLoaded().then((categories) => {
        if (currentEditingProduct !== product) return;
        const selectedNow = Array.from(
          document.querySelectorAll('input[name="editProdTags"]:checked'),
        ).map((cb) => cb.value);
        renderCategoryCheckboxes(tagsGroup, categories, {
          inputName: "editProdTags",
          idPrefix: "edit-prod-tag",
          selectedTags: selectedNow.length > 0 ? selectedNow : currentTags,
          preserveUnknownSelected: true,
        });
      });
    }
  }

  const currentShippings = normalizeShipping(product.shipping);
  document.querySelectorAll(".edit-prod-shipping-cb").forEach((cb) => {
    cb.checked = currentShippings.includes(cb.value);
  });

  const isDirect = editMode === "direct";
  const isAuctionSelling = editMode === "auction-selling";
  const isAuctionDelisted = editMode === "auction-delisted";

  if (priceContainer) priceContainer.hidden = !isDirect;
  if (qtyContainer) qtyContainer.hidden = !isDirect;
  if (auctionReadonlyContainer) auctionReadonlyContainer.hidden = !isAuctionSelling;
  if (auctionFieldsContainer) auctionFieldsContainer.hidden = !isAuctionDelisted;

  if (priceInput) {
    priceInput.required = isDirect;
    priceInput.value = isDirect ? (product.price ?? 0) : "";
  }
  if (priceLabel && isDirect) priceLabel.textContent = "直購價格 (NT$)";
  if (qtyInput) {
    qtyInput.required = isDirect;
    qtyInput.value = isDirect ? (product.quantity ?? 1) : 1;
  }

  if (isAuctionSelling) {
    const roStartPrice = document.getElementById("edit-auction-ro-start-price");
    const roIncrement = document.getElementById("edit-auction-ro-increment");
    const roRestricted = document.getElementById("edit-auction-ro-restricted");
    const roEndTime = document.getElementById("edit-auction-ro-endtime");
    if (roStartPrice) roStartPrice.textContent = product.startPrice ?? 0;
    if (roIncrement) roIncrement.textContent = product.bidIncrement ?? 1;
    if (roRestricted) roRestricted.textContent = product.restrictedMinutes ?? 0;
    if (roEndTime) roEndTime.textContent = formatDateTime(product.endTime);
  }

  if (startPriceInput) {
    startPriceInput.min = product.strictListing ? "1" : "0";
    startPriceInput.required = isAuctionDelisted;
    startPriceInput.value = isAuctionDelisted ? (product.startPrice ?? 0) : "";
  }
  if (bidIncrementInput) {
    bidIncrementInput.required = isAuctionDelisted;
    bidIncrementInput.value = isAuctionDelisted ? (product.bidIncrement ?? 1) : "";
  }
  if (endTimeInput) {
    endTimeInput.required = isAuctionDelisted;
    if (isAuctionDelisted) {
      const minDateTime = getCurrentLocalDateTimeString();
      endTimeInput.min = minDateTime;
      const existingEndMs = product.endTime ? Date.parse(product.endTime) : NaN;
      endTimeInput.value =
        !Number.isNaN(existingEndMs) && existingEndMs > Date.now()
          ? toLocalDateTimeInputValue(product.endTime)
          : "";
    } else {
      endTimeInput.value = "";
    }
  }
  if (restrictedInput) {
    restrictedInput.value = isAuctionDelisted ? (product.restrictedMinutes ?? 0) : 0;
  }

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

  ensureCategoriesLoaded();

  const tagsError = document.getElementById("edit-tags-error");
  const tagsGroup = document.getElementById("edit-prod-tags-group");
  if (tagsGroup) {
    tagsGroup.addEventListener("change", (event) => {
      if (event.target?.name === "editProdTags" && tagsError) {
        tagsError.hidden = true;
      }
    });
  }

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

    const selectedShippings = Array.from(
      document.querySelectorAll(".edit-prod-shipping-cb:checked"),
    ).map((cb) => cb.value);
    if (selectedShippings.length === 0) {
      alert("請至少選擇一種運送方式！");
      return;
    }

    const desc = descInput?.value.trim() || "";
    if (currentEditingProduct.strictListing && currentEditingProduct.type === "auction" && !desc) {
      alert("請填寫競標商品介紹！");
      descInput?.focus();
      return;
    }
    if (desc.length > 2000) {
      alert("商品介紹不可超過 2000 字！");
      descInput?.focus();
      return;
    }

    const payload = {
      name,
      desc,
      shipping: selectedShippings,
      tags: Array.from(new Set(checkedTags)),
    };

    if (currentEditMode === "direct") {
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

      payload.price = price;
      payload.quantity = quantity;
    } else if (currentEditMode === "auction-delisted") {
      const startPriceInput = document.getElementById("edit-auction-start-price");
      const bidIncrementInput = document.getElementById("edit-auction-bid-increment");
      const endTimeInput = document.getElementById("edit-auction-end-time");
      const restrictedInput = document.getElementById("edit-auction-restricted-minutes");

      const startPrice = Number(startPriceInput?.value);
      const minimum = currentEditingProduct.strictListing ? 1 : 0;
      if (!Number.isInteger(startPrice) || startPrice < minimum) {
        alert(`起標價必須為 ${minimum} 以上的整數！`);
        startPriceInput?.focus();
        return;
      }

      const bidIncrement = Number(bidIncrementInput?.value);
      if (!Number.isInteger(bidIncrement) || bidIncrement < 1) {
        alert("每標最低增額必須為 1 以上的整數！");
        bidIncrementInput?.focus();
        return;
      }

      const endTimeRaw = endTimeInput?.value?.trim();
      const endTimeDate = endTimeRaw ? new Date(endTimeRaw) : null;
      if (!endTimeDate || Number.isNaN(endTimeDate.getTime()) || endTimeDate.getTime() <= Date.now()) {
        alert("競標截止時間必須晚於目前時間！");
        endTimeInput?.focus();
        return;
      }

      const restrictedMinutes =
        restrictedInput?.value === "" ? (currentEditingProduct.restrictedMinutes ?? 0) : Number(restrictedInput?.value);
      if (!Number.isInteger(restrictedMinutes) || restrictedMinutes < 0) {
        alert("壓哨限制分鐘數必須為 0 以上的整數！");
        restrictedInput?.focus();
        return;
      }
      if (restrictedMinutes > 0 && endTimeDate.getTime() - Date.now() <= restrictedMinutes * 60 * 1000) {
        alert("壓哨出價限制時間不可大於或等於總競標時長！");
        restrictedInput?.focus();
        return;
      }

      payload.startPrice = startPrice;
      payload.bidIncrement = bidIncrement;
      payload.endTime = endTimeDate.toISOString();
      payload.restrictedMinutes = restrictedMinutes;
    }

    const selectedFile = imageInput?.files?.[0] || null;

    isSubmitting = true;
    if (submitButton) {
      submitButton.disabled = true;
      submitButton.textContent = "儲存中…";
    }

    try {
      if (selectedFile) {
        const files = Array.from(imageInput.files);
        if (files.length > 5) throw new Error("含封面最多 5 張圖片。");
        payload.image = await uploadProductImage(selectedFile);
        payload.additionalImages = [];
        for (const file of files.slice(1)) payload.additionalImages.push(await uploadProductImage(file));
      } else if (document.getElementById("clear-extra-images")?.checked) {
        payload.additionalImages = [];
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
