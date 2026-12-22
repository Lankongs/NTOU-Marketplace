/**
 * 首頁商品搜尋／篩選條件的純函式：可在瀏覽器及 Node.js 測試共用。
 * 不依賴 DOM、網路、資料庫或第三方套件。
 */
import { DEFAULT_CATEGORY } from "./productCategories.mjs";

const FILTER_KEYS = ["type", "status", "sort"];
const VALUES = {
  type: { direct: "直購", auction: "競標" },
  status: { selling: "販售中", sold: "已售出" },
  sort: { price_asc: "價格由低到高", price_desc: "價格由高到低" },
};

export function buildProductFilters(search = "", category = DEFAULT_CATEGORY) {
  const params = new URLSearchParams(search);
  const filters = {};
  const keyword = params.get("keyword")?.trim();
  if (keyword) filters.keyword = keyword;
  if (category && category !== DEFAULT_CATEGORY) filters.tag = category;
  for (const key of FILTER_KEYS) {
    const value = params.get(key);
    if (value && Object.hasOwn(VALUES[key], value)) filters[key] = value;
  }
  return filters;
}

export function getActiveFilterLabels(filters) {
  const labels = [];
  if (filters.keyword) labels.push(`關鍵字：${filters.keyword}`);
  if (filters.tag) labels.push(`分類：${filters.tag}`);
  for (const key of FILTER_KEYS) {
    const name = VALUES[key][filters[key]];
    if (name) labels.push(name);
  }
  return labels;
}

export function buildFilterNavigationUrl(search = "", { key, value, keyword, clear = false } = {}) {
  const params = new URLSearchParams();
  const original = new URLSearchParams(search);
  // 保留頁面中的搜尋關鍵字；使用者有編輯搜尋框時以最新內容為準。
  const nextKeyword = keyword === undefined ? original.get("keyword")?.trim() : String(keyword).trim();
  if (nextKeyword) params.set("keyword", nextKeyword);
  if (!clear) {
    for (const filterKey of FILTER_KEYS) {
      const nextValue = filterKey === key ? value : original.get(filterKey);
      if (nextValue && Object.hasOwn(VALUES[filterKey], nextValue)) {
        params.set(filterKey, nextValue);
      }
    }
  }
  const query = params.toString();
  return `./index.html${query ? `?${query}` : ""}`;
}
