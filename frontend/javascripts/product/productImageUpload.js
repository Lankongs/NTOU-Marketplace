import { api } from "../auth/api.js";

const MAX_IMAGE_BYTES = 5 * 1024 * 1024;
const MAX_IMAGE_DIMENSION = 1200;
const IMAGE_QUALITY = 0.82;

// 先檢查原檔，避免超大檔案或偽裝的 GIF、SVG 經過 Canvas 後變成合法格式。
export async function validateImageFile(file) {
  if (!file?.size) throw new Error("請選擇非空白的圖片檔案。");
  if (file.size > MAX_IMAGE_BYTES) throw new Error("每張圖片不可超過 5 MB。");

  const header = new Uint8Array(await file.slice(0, 16).arrayBuffer());
  const matches = (offset, ...bytes) => bytes.every((byte, i) => header[offset + i] === byte);
  let type;
  if (matches(0, 0xff, 0xd8, 0xff)) {
    type = "image/jpeg";
  } else if (matches(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) {
    // 避免瀏覽器替動畫 PNG 轉檔，只保留第一幀。
    const bytes = new Uint8Array(await file.arrayBuffer());
    const view = new DataView(bytes.buffer);
    for (let offset = 8; offset + 12 <= bytes.length;) {
      const size = view.getUint32(offset);
      const tag = String.fromCharCode(...bytes.subarray(offset + 4, offset + 8));
      if (["acTL", "fcTL", "fdAT"].includes(tag)) throw new Error("請使用靜態 PNG 圖片。");
      if (tag === "IEND") break;
      offset += 12 + size;
    }
    type = "image/png";
  } else if (matches(0, 0x52, 0x49, 0x46, 0x46) && matches(8, 0x57, 0x45, 0x42, 0x50)
      && new DataView(header.buffer).getUint32(4, true) === file.size - 8) {
    // 先擋動畫，避免 Canvas 只取第一幀後失去動畫標記。
    const bytes = new Uint8Array(await file.arrayBuffer());
    const view = new DataView(bytes.buffer);
    let offset = 12;
    while (offset < bytes.length) {
      if (offset + 8 > bytes.length) throw new Error("WebP 圖片不完整。");
      const tag = String.fromCharCode(...bytes.subarray(offset, offset + 4));
      const size = view.getUint32(offset + 4, true);
      if (tag === "ANIM" || tag === "ANMF" || (tag === "VP8X" && (bytes[offset + 8] & 2))) {
        throw new Error("請選擇靜態 WebP 圖片。");
      }
      offset += 8 + size + (size & 1);
    }
    if (offset !== bytes.length) throw new Error("WebP 圖片不完整。");
    type = "image/webp";
  }
  if (!type || (file.type && file.type !== type)) {
    throw new Error("圖片內容與格式不符，請選擇 JPEG、PNG 或 WebP。");
  }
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
    // 圖片解碼完成後再交給 Canvas，避免送出僅有檔頭的檔案。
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
 * 4. 最後確認壓縮結果也符合上傳限制。
 */
export async function compressImageFile(file) {
  await validateImageFile(file);
  const loaded = await loadImageSource(file).catch(() => {
    throw new Error("無法解碼圖片，請確認圖片內容完整。");
  });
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
      file.type &&
      file.size <= blob.size
    ) {
      resultFile = file;
    } else {
      const ext = blob.type === "image/webp" ? ".webp" : ".jpg";
      const baseName = (file.name || "product").replace(/\.[^.]+$/, "");
      resultFile = new File([blob], `${baseName}${ext}`, { type: blob.type });
    }

    if (resultFile !== file) await validateImageFile(resultFile);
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
      const error = new Error(response.status === 413 ? "每張圖片最多 5 MB，整份請求最多 6 MB。"
        : result?.message || `圖片上傳失敗（HTTP ${response.status}）。`);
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
