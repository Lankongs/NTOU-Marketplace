import { api, post } from "../auth/api.js";
import { addCards } from "../mainArea/cardsList.js";

const MAX_IMAGE_BYTES = 2 * 1024 * 1024;
const MAX_IMAGE_DIMENSION = 1200;
const IMAGE_QUALITY = 0.82;
const ALLOWED_IMAGE_TYPES = new Set(["image/jpeg", "image/png", "image/webp"]);

// 初始化
function init() {
  // 若當前頁面存在 #product-form-area（即位於 addProducts.html），初始化表單邏輯
  const formArea = document.getElementById("product-form-area");
  if (formArea) {
    initProductForm(formArea);
  }
}

// 保留給尚未串接後端的競標模式使用
function readFileAsDataURL(file) {
  return new Promise((resolve) => {
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result || "");
    reader.onerror = () => resolve("");
    reader.readAsDataURL(file);
  });
}

/**
 * 將使用者選取的圖片檔案載入成可供 Canvas 繪製的圖片物件並取得原始寬高。
 * 優先使用效能較佳的 createImageBitmap；若瀏覽器不支援則改用 Image 物件備援。
 * 回傳的 close() 用於繪製完成後釋放圖片記憶體。
 */
function loadImageSource(file) {
  if (typeof createImageBitmap === "function") {
    return createImageBitmap(file).then((bitmap) => ({
      source: bitmap,
      width: bitmap.width,
      height: bitmap.height,
      close: () => bitmap.close(),
    }));
  }

  return new Promise((resolve, reject) => {
    const url = URL.createObjectURL(file);
    const img = new Image();
    img.onload = () => {
      URL.revokeObjectURL(url);
      resolve({
        source: img,
        width: img.naturalWidth,
        height: img.naturalHeight,
        close: () => {},
      });
    };
    img.onerror = () => {
      URL.revokeObjectURL(url);
      reject(new Error("無法讀取圖片檔案，請確認格式是否正確。"));
    };
    img.src = url;
  });
}

/**
 * 將 canvas.toBlob() 的回呼介面包裝成 Promise，
 * 方便以 async / await 取得壓縮後的圖片二進位檔（Blob）。
 */
function canvasToBlob(canvas, type, quality) {
  return new Promise((resolve) => {
    canvas.toBlob((blob) => resolve(blob), type, quality);
  });
}

/**
 * 在上傳前使用離屏 Canvas 壓縮圖片以節省資料庫空間：
 * 1. 驗證檔案為圖片，並將最長邊等比縮放至 1200px 以內。
 * 2. 優先轉存為 WebP（品質 0.82）；若瀏覽器不支援 WebP 編碼則補白底改轉 JPEG。
 * 3. 若原圖本身已是支援格式、未縮放且檔案更小，則直接沿用原圖。
 * 4. 最後確認檔案大小不超過 2MB 後回傳 File 物件。
 */
async function compressImageFile(file) {
  if (!file || !file.type || !file.type.startsWith("image/")) {
    throw new Error("請選擇有效的圖片檔案（JPEG、PNG 或 WebP）。");
  }

  const loaded = await loadImageSource(file);
  try {
    const { source, width, height } = loaded;
    const longestSide = Math.max(width, height);
    const scale = longestSide > MAX_IMAGE_DIMENSION ? MAX_IMAGE_DIMENSION / longestSide : 1;
    const targetWidth = Math.max(1, Math.round(width * scale));
    const targetHeight = Math.max(1, Math.round(height * scale));

    const canvas = document.createElement("canvas");
    canvas.width = targetWidth;
    canvas.height = targetHeight;
    const ctx = canvas.getContext("2d");
    if (!ctx) {
      throw new Error("瀏覽器無法處理圖片壓縮，請稍後再試。");
    }
    ctx.drawImage(source, 0, 0, targetWidth, targetHeight);

    let blob = await canvasToBlob(canvas, "image/webp", IMAGE_QUALITY);
    if (!blob || blob.type !== "image/webp") {
      // 少數不支援 WebP 編碼的瀏覽器降級為 JPEG，先填白底避免透明 PNG 變黑底
      ctx.fillStyle = "#ffffff";
      ctx.fillRect(0, 0, targetWidth, targetHeight);
      ctx.drawImage(source, 0, 0, targetWidth, targetHeight);
      blob = await canvasToBlob(canvas, "image/jpeg", IMAGE_QUALITY);
    }

    if (!blob) {
      throw new Error("圖片壓縮失敗，請更換圖片再試。");
    }

    let resultFile;
    if (
      scale === 1 &&
      ALLOWED_IMAGE_TYPES.has(file.type) &&
      file.size <= blob.size
    ) {
      resultFile = file;
    } else {
      const ext = blob.type === "image/webp" ? ".webp" : ".jpg";
      const baseName = (file.name || "product").replace(/\.[^.]+$/, "");
      resultFile = new File([blob], `${baseName}${ext}`, { type: blob.type });
    }

    if (resultFile.size > MAX_IMAGE_BYTES) {
      throw new Error("壓縮後圖片仍超過 2MB，請選擇較小的圖片。");
    }
    return resultFile;
  } finally {
    loaded.close();
  }
}

/**
 * 壓縮並上傳商品圖片至後端（POST /api/products/images）：
 * 先呼叫 compressImageFile() 壓縮，再向 /api/auth/csrf 取得 CSRF Token，
 * 以 multipart/form-data 送出（若遇 403 會重取 Token 重試一次），
 * 成功後回傳後端核發的圖片路徑（例如 /api/products/images/{id}）供寫入 productData.image。
 */
async function uploadProductImage(file) {
  const compressedFile = await compressImageFile(file);

  for (let attempt = 0; attempt < 2; attempt++) {
    const csrf = await api("/api/auth/csrf");
    const formData = new FormData();
    formData.append("file", compressedFile);

    const response = await fetch("/api/products/images", {
      method: "POST",
      credentials: "same-origin",
      headers: { [csrf.headerName]: csrf.token },
      body: formData,
    });

    let result = null;
    try {
      result = await response.json();
    } catch {
      // 非 JSON 錯誤仍保留狀態碼
    }

    if (response.status === 403 && attempt === 0) {
      continue;
    }
    if (!response.ok) {
      const error = new Error(result?.message || `圖片上傳失敗（HTTP ${response.status}）。`);
      error.status = response.status;
      throw error;
    }
    if (typeof result?.url !== "string" || !result.url) {
      throw new Error("圖片上傳回應格式不正確。");
    }
    return result.url;
  }

  throw new Error("驗證已失效，請重新整理後再試。");
}

// 取得本地當前時間字串（格式為 YYYY-MM-DDTHH:mm），用於設定 datetime-local 的 min 屬性
function getCurrentLocalDateTimeString() {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, "0");
  const d = String(now.getDate()).padStart(2, "0");
  const h = String(now.getHours()).padStart(2, "0");
  const min = String(now.getMinutes()).padStart(2, "0");
  return `${y}-${m}-${d}T${h}:${min}`;
}

// 初始化 addProducts.html 上的表單互動與送出事件
function initProductForm(formArea) {
  // 預設渲染「直購模式」的欄位（此時競標欄位完全不在 DOM 中）
  renderDynamicFields("direct");

  // 綁定「返回主頁」事件
  const cancelButton = formArea.querySelector("#cancel-button");
  if (cancelButton) {
    cancelButton.addEventListener("click", () => {
      window.location.assign("./index.html");
    });
  }

  // 綁定「直購 / 競標」切換事件
  const typeRadios = formArea.querySelectorAll('input[name="listingType"]');
  typeRadios.forEach((radio) => {
    radio.addEventListener("change", (e) =>
      renderDynamicFields(e.target.value),
    );
  });

  // 當勾選任一標籤時，隱藏未選標籤的錯誤提示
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
  let isSubmitting = false;

  form.addEventListener("submit", async function (event) {
    event.preventDefault(); // 阻止頁面預設跳轉
    if (isSubmitting) return;

    // 0. 檢查並收集商品標籤（確保每張商品卡皆有一個以上的標籤）
    const checkedTags = Array.from(
      formArea.querySelectorAll('input[name="prodTags"]:checked'),
    ).map((cb) => cb.value);

    if (checkedTags.length === 0) {
      if (tagsError) tagsError.hidden = false;
      return;
    }

    // 1. 判斷當前模式（直購 / 競標）
    const selectedType = formArea.querySelector(
      'input[name="listingType"]:checked',
    ).value;

    // 2. 收集運送方式（多選陣列）
    const selectedShippings = Array.from(
      document.querySelectorAll(".prod-shipping-cb:checked"),
    ).map((cb) => cb.value);

    if (selectedShippings.length === 0) {
      alert("請至少選擇一種運送方式！");
      return;
    }

    const imageInput = document.getElementById("prod-image");
    const selectedFile = imageInput?.files?.[0] || null;

    if (selectedType === "direct") {
      // 【直購模式】：串接後端 API，不寫入 sessionStorage
      const name = document.getElementById("prod-name").value.trim();
      const desc = document.getElementById("prod-desc").value.trim();
      const price = Number(document.getElementById("direct-price").value);
      const quantity = Number(document.getElementById("direct-quantity").value);

      if (!name) {
        alert("請輸入商品名稱！");
        document.getElementById("prod-name").focus();
        return;
      }
      if (!Number.isInteger(price) || price < 0) {
        alert("價格必須為 0 以上的整數！");
        document.getElementById("direct-price").focus();
        return;
      }
      if (!Number.isInteger(quantity) || quantity < 1) {
        alert("數量必須為 1 以上的整數！");
        document.getElementById("direct-quantity").focus();
        return;
      }

      const allTags = Array.from(new Set(["推薦", ...checkedTags]));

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
          price,
          quantity,
        };

        await post("/api/products", productData);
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
      return;
    }

    if (selectedType === "auction") {
      // 【競標模式】：暫維持原前端流程，待後續串接競標 API
      const allTags = Array.from(new Set(["推薦", "我的商品", ...checkedTags]));
      const endTimeInput = document.getElementById("auction-end-time");
      const endTimeValue = endTimeInput ? endTimeInput.value : "";
      const endTimeMs = new Date(endTimeValue).getTime();

      if (!endTimeValue || isNaN(endTimeMs) || endTimeMs <= Date.now()) {
        alert("結標時間不可定在當前時間之前！請重新設定結標時間。");
        if (endTimeInput) endTimeInput.focus();
        return;
      }

      const restrictedMinutes = Number(
        document.getElementById("auction-restricted-minutes").value || 0,
      );
      const totalDurationMinutes = (endTimeMs - Date.now()) / (1000 * 60);

      if (restrictedMinutes > 0 && totalDurationMinutes <= restrictedMinutes) {
        const roundedDuration = Math.max(1, Math.floor(totalDurationMinutes));
        alert(
          `設定不可行！壓哨出價限制時間（${restrictedMinutes} 分鐘）不可大於或等於總競標時長（約 ${roundedDuration} 分鐘）。\n此設定將導致商品一上架即因無人有出價紀錄而完全無法出價！請縮短壓哨限制時間或延長結標時間。`,
        );
        document.getElementById("auction-restricted-minutes").focus();
        return;
      }

      let imageUrl = "";
      if (selectedFile) {
        imageUrl = await readFileAsDataURL(selectedFile);
      }

      const startPrice = Number(
        document.getElementById("auction-start-price").value,
      );
      const productData = {
        type: selectedType,
        name: document.getElementById("prod-name").value,
        desc: document.getElementById("prod-desc").value,
        shipping: selectedShippings,
        image: imageUrl,
        tags: allTags,
        status: "selling",
        currentPrice: startPrice,
        startPrice,
        bidIncrement: Number(
          document.getElementById("auction-bid-increment").value,
        ),
        endTime: endTimeValue,
        restrictedMinutes,
        bids: [],
      };

      addCards(productData);
      window.location.assign("./index.html");
    }
  });
}

// 根據選擇動態替換欄位（保留原有 Tag 結構不變）
function renderDynamicFields(type) {
  const container = document.getElementById("dynamic-fields");
  if (!container) return;

  if (type === "direct") {
    // 【直購模式欄位】：價格、數量
    container.innerHTML = `
          <div class="row">
            <div class="col-md-6 mb-3">
              <label for="direct-price" class="form-label">價格 <span class="text-danger">*</span></label>
              <input type="number" class="form-control" id="direct-price" placeholder="NT$" min="0" required>
            </div>
            <div class="col-md-6 mb-3">
              <label for="direct-quantity" class="form-label">數量 <span class="text-danger">*</span></label>
              <input type="number" class="form-control" id="direct-quantity" placeholder="件數" min="1" value="1"
  required>
            </div>
          </div>
        `;
  } else if (type === "auction") {
    // 【競標模式欄位】：起標價、每標最低增額、結標時間
    container.innerHTML = `
          <div class="row">
            <div class="col-md-6 mb-3">
              <label for="auction-start-price" class="form-label">起標價 <span class="text-danger">*</span></label>
              <input type="number" class="form-control" id="auction-start-price" placeholder="NT$" min="0" required>
            </div>
            <div class="col-md-6 mb-3">
              <label for="auction-bid-increment" class="form-label">每標最低增額 <span class="text-danger">*</span></label>
              <input type="number" class="form-control" id="auction-bid-increment" placeholder="如：50" min="1"
  required>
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
                <input type="number" class="form-control" id="auction-restricted-minutes" placeholder="如：5" min="0"
  value="0">
                <div class="form-text text-muted">
                  結標前最後幾分鐘僅限「已有出價紀錄者」可繼續出價（輸入 0 表示不限制，且不可大於或等於總競標時間）。
                </div>
          </div>
        `;
  }
}

window.addEventListener("load", init);
