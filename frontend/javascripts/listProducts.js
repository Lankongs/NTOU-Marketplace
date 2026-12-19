import { restrictNew } from './auth/trading.js';
import { createProduct } from "./product/productApi.js";
import { getCurrentLocalDateTimeString } from "./product/productFormat.js";
import { uploadProductImage } from "./product/productImageUpload.js";

/**
 * 依選中的商品模式（直購／競標）驗證並收集專屬欄位；
 * 若驗證未通過會提示錯誤並回傳 null，通過則回傳專屬欄位物件。
 */
function collectModeSpecificFields(selectedType) {
  if (selectedType === "direct") {
    const priceInput = document.getElementById("direct-price");
    const quantityInput = document.getElementById("direct-quantity");
    const price = Number(priceInput.value);
    const quantity = Number(quantityInput.value);

    if (!Number.isInteger(price) || price < 0) {
      alert("價格必須為 0 以上的整數！");
      priceInput.focus();
      return null;
    }
    if (!Number.isInteger(quantity) || quantity < 1) {
      alert("數量必須為 1 以上的整數！");
      quantityInput.focus();
      return null;
    }
    return { price, quantity };
  }

  if (selectedType === "auction") {
    const startPriceInput = document.getElementById("auction-start-price");
    const bidIncrementInput = document.getElementById("auction-bid-increment");
    const endTimeInput = document.getElementById("auction-end-time");
    const restrictedInput = document.getElementById("auction-restricted-minutes");

    const startPrice = Number(startPriceInput.value);
    const bidIncrement = Number(bidIncrementInput.value);
    const endTimeValue = endTimeInput ? endTimeInput.value : "";
    const endTimeMs = new Date(endTimeValue).getTime();
    const restrictedMinutes = Number(restrictedInput?.value || 30);

    if (!Number.isInteger(startPrice) || startPrice < 1) {
      alert("起標價必須為 1 以上的整數！");
      startPriceInput.focus();
      return null;
    }
    if (!Number.isInteger(bidIncrement) || bidIncrement < 1) {
      alert("每標最低增額必須為 1 以上的整數！");
      bidIncrementInput.focus();
      return null;
    }
    if (!endTimeValue || isNaN(endTimeMs) || endTimeMs <= Date.now()) {
      alert("結標時間不可定在當前時間之前！請重新設定結標時間。");
      if (endTimeInput) endTimeInput.focus();
      return null;
    }
    if (!Number.isInteger(restrictedMinutes) || restrictedMinutes < 0) {
      alert("壓哨出價限制必須為 0 以上的整數！");
      if (restrictedInput) restrictedInput.focus();
      return null;
    }

    const totalDurationMinutes = (endTimeMs - Date.now()) / (1000 * 60);
    if (restrictedMinutes > 0 && totalDurationMinutes <= restrictedMinutes) {
      const roundedDuration = Math.max(1, Math.floor(totalDurationMinutes));
      alert(
        `設定不可行！壓哨出價限制時間（${restrictedMinutes} 分鐘）不可大於或等於總競標時長（約 ${roundedDuration} 分鐘）。\n此設定將導致商品一上架即因無人有出價紀錄而完全無法出價！請縮短壓哨限制時間或延長結標時間。`,
      );
      if (restrictedInput) restrictedInput.focus();
      return null;
    }

    return {
      startPrice,
      bidIncrement,
      // 轉為標準 ISO-8601 UTC 字串，對應後端 Instant 型別
      endTime: new Date(endTimeMs).toISOString(),
      restrictedMinutes,
    };
  }

  alert("未知的商品模式！");
  return null;
}

// 根據選擇動態替換欄位（保留原有 Tag 結構不變）
function renderDynamicFields(type) {
  const container = document.getElementById("dynamic-fields");
  if (!container) return;

  if (type === "direct") {
    container.innerHTML = `
          <div class="row">
            <div class="col-md-6 mb-3">
              <label for="direct-price" class="form-label">價格 <span class="text-danger">*</span></label>
              <input type="number" class="form-control" id="direct-price" placeholder="NT$" min="0" required>
            </div>
            <div class="col-md-6 mb-3">
              <label for="direct-quantity" class="form-label">數量 <span class="text-danger">*</span></label>
              <input type="number" class="form-control" id="direct-quantity" placeholder="件數" min="1" value="1" required>
            </div>
          </div>
        `;
  } else if (type === "auction") {
    container.innerHTML = `
          <div class="row">
            <div class="col-md-6 mb-3">
              <label for="auction-start-price" class="form-label">起標價 <span class="text-danger">*</span></label>
              <input type="number" class="form-control" id="auction-start-price" placeholder="NT$" min="1" required>
            </div>
            <div class="col-md-6 mb-3">
              <label for="auction-bid-increment" class="form-label">每標最低增額 <span class="text-danger">*</span></label>
              <input type="number" class="form-control" id="auction-bid-increment" placeholder="如：50" min="1" required>
            </div>
          </div>
          <div class="mb-3">
            <label for="auction-end-time" class="form-label">結標時間 <span class="text-danger">*</span></label>
            <input type="datetime-local" class="form-control" id="auction-end-time" min="${getCurrentLocalDateTimeString()}" required>
          </div>
          <div class="mb-3">
                <label for="auction-restricted-minutes" class="form-label">
                  壓哨出價限制 (分鐘)
                </label>
                <input type="number" class="form-control" id="auction-restricted-minutes" placeholder="預設 30" min="0" value="30">
                <div class="form-text text-muted">
                  結標前最後幾分鐘僅限「已有出價紀錄者」可繼續出價（輸入 0 表示不限制，且不可大於或等於總競標時間）。
                </div>
          </div>
        `;
  }
}

// 初始化 addProducts.html 上的表單互動與送出事件
function initProductForm(formArea) {
  renderDynamicFields("direct");

  const cancelButton = formArea.querySelector("#cancel-button");
  if (cancelButton) {
    cancelButton.addEventListener("click", () => {
      window.location.assign("./index.html");
    });
  }

  const typeRadios = formArea.querySelectorAll('input[name="listingType"]');
  typeRadios.forEach((radio) => {
    radio.addEventListener("change", (e) => renderDynamicFields(e.target.value));
  });

  const tagCheckboxes = formArea.querySelectorAll('input[name="prodTags"]');
  const tagsError = formArea.querySelector("#tags-error");
  tagCheckboxes.forEach((cb) => {
    cb.addEventListener("change", () => {
      if (tagsError) tagsError.hidden = true;
    });
  });

  const form = formArea.querySelector("#product-listing-form");
  if (!form) return;

  const submitButton = form.querySelector('button[type="submit"]');
  restrictNew(submitButton);
  let isSubmitting = false;

  form.addEventListener("submit", async function (event) {
    event.preventDefault();
    if (isSubmitting) return;

    const checkedTags = Array.from(
      formArea.querySelectorAll('input[name="prodTags"]:checked'),
    ).map((cb) => cb.value);

    if (checkedTags.length === 0) {
      if (tagsError) tagsError.hidden = false;
      return;
    }

    const selectedType = formArea.querySelector(
      'input[name="listingType"]:checked',
    ).value;

    const nameInput = document.getElementById("prod-name");
    const name = nameInput.value.trim();
    const desc = document.getElementById("prod-desc").value.trim();
    if (!name) {
      alert("請輸入商品名稱！");
      nameInput.focus();
      return;
    }

    const selectedShippings = Array.from(
      document.querySelectorAll(".prod-shipping-cb:checked"),
    ).map((cb) => cb.value);

    if (selectedShippings.length === 0) {
      alert("請至少選擇一種運送方式！");
      return;
    }

    const modeFields = collectModeSpecificFields(selectedType);
    if (!modeFields) return;

    const imageInput = document.getElementById("prod-image");
    const selectedFile = imageInput?.files?.[0] || null;
    if (!selectedFile) {
      alert("請上傳商品圖片！");
      imageInput?.focus();
      return;
    }
    if (selectedType === "auction" && !desc) {
      alert("請填寫競標商品介紹！");
      document.getElementById("prod-desc").focus();
      return;
    }
    const allTags = Array.from(new Set(checkedTags));

    isSubmitting = true;
    if (submitButton) {
      submitButton.disabled = true;
      submitButton.textContent = "刊登中…";
    }

    try {
      let imageUrl = "";
      if (selectedFile) {
        imageUrl = await uploadProductImage(selectedFile);
      }

      const productData = {
        type: selectedType,
        name,
        desc,
        shipping: selectedShippings,
        image: imageUrl,
        tags: allTags,
        status: "selling",
        ...modeFields,
      };

      await createProduct(productData);
      alert("商品上架成功！");
      window.location.assign("./index.html");
    } catch (error) {
      if (error?.status === 401) {
        alert("請先登入後再刊登商品。");
        window.location.assign("./login.html");
        return;
      }
      const message =
        error instanceof TypeError
          ? "無法連線至伺服器，請確認 Spring Boot 後端仍在執行。"
          : error.message || "刊登商品失敗，請稍後再試。";
      alert(message);
      isSubmitting = false;
      if (submitButton) {
        submitButton.disabled = false;
        submitButton.textContent = "確認刊登";
      }
    }
  });
}

function init() {
  const formArea = document.getElementById("product-form-area");
  if (formArea) {
    initProductForm(formArea);
  }
}

window.addEventListener("load", init);
