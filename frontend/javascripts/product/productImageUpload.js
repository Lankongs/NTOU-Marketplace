import { api } from "../auth/api.js";

const MAX_IMAGE_BYTES = 2 * 1024 * 1024;
const MAX_IMAGE_DIMENSION = 1200;
const IMAGE_QUALITY = 0.82;
const ALLOWED_IMAGE_TYPES = new Set(["image/jpeg", "image/png", "image/webp"]);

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
export async function compressImageFile(file) {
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
 * 成功後回傳後端核發的圖片路徑（例如 /api/products/images/{id}）。
 */
export async function uploadProductImage(file) {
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
