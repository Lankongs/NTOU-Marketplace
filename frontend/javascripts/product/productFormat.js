/**
 * 商品資料格式化、正規化與安全檢查工具（純函式，不操作 DOM 或發送網路請求）。
 */

/**
 * 將動態文字轉成安全 HTML 實體，避免商品名稱、描述等欄位造成 XSS。
 */
export function escapeHTML(value) {
  return String(value ?? "").replace(/[&<>"']/g, (char) => ({
    "&": "&amp;",
    "<": "&lt;",
    ">": "&gt;",
    '"': "&quot;",
    "'": "&#39;",
  }[char]));
}

/**
 * 檢查圖片網址是否屬於允許的安全路徑，防止惡意協議（如 javascript:）被寫入 img src。
 */
export function isSafeImageUrl(url) {
  if (typeof url !== "string") return false;
  const trimmed = url.trim();
  return /^(\/api\/products\/images\/[A-Za-z0-9_-]+|data:image\/|https?:\/\/)/i.test(trimmed);
}

/**
 * 將商品 tags 欄位正規化為字串陣列，避免後端舊資料為 null 時出錯。
 */
export function normalizeCardTags(card) {
  if (Array.isArray(card?.tags) && card.tags.length > 0) {
    return card.tags;
  }
  return [];
}

/**
 * 將運送方式正規化為字串陣列，相容陣列與舊版單一字串。
 */
export function normalizeShipping(shipping) {
  if (Array.isArray(shipping)) {
    return shipping
      .filter((item) => typeof item === "string" && item.trim())
      .map((item) => item.trim());
  }
  if (typeof shipping === "string" && shipping.trim()) {
    return [shipping.trim()];
  }
  return [];
}

/**
 * 將運送方式正規化為可顯示文字。
 */
export function formatShipping(shipping) {
  const list = normalizeShipping(shipping);
  return list.length > 0 ? list.join("、") : "未指定";
}

/**
 * 正規化後端回傳的商品資料：
 * - 若舊資料沒有 status 欄位，比照後端查詢規則視為 selling（販售中）。
 */
export function normalizeProduct(product) {
  const status =
    product?.status === "delisted"
      ? "delisted"
      : product?.status === "sold"
        ? "sold"
        : "selling";

  return {
    ...product,
    id: product?.id != null ? String(product.id) : "",
    status,
    tags: normalizeCardTags(product),
    shipping: normalizeShipping(product?.shipping),
  };
}

/**
 * 將後端回傳的結標時間（含 ISO-8601 Instant）轉為本地時間顯示（YYYY/MM/DD HH:mm）。
 */
export function formatDateTime(rawTime, emptyText = "未指定") {
  if (!rawTime) return emptyText;
  const date = new Date(rawTime);
  if (Number.isNaN(date.getTime())) {
    return String(rawTime).replace(/-/g, "/").replace("T", " ");
  }
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  const h = String(date.getHours()).padStart(2, "0");
  const min = String(date.getMinutes()).padStart(2, "0");
  return `${y}/${m}/${d} ${h}:${min}`;
}

/**
 * 取得本地當前時間字串（格式為 YYYY-MM-DDTHH:mm），用於設定 datetime-local 的 min 屬性。
 */
export function getCurrentLocalDateTimeString() {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, "0");
  const d = String(now.getDate()).padStart(2, "0");
  const h = String(now.getHours()).padStart(2, "0");
  const min = String(now.getMinutes()).padStart(2, "0");
  return `${y}-${m}-${d}T${h}:${min}`;
}
