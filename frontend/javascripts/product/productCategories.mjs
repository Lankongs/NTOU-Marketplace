/**
 * 商品種類（標籤）共用模組：
 * 由後端 GET /api/products/categories 取得唯一權威清單，
 * 並提供離線／demo 備援與首頁側邊欄、刊登／編輯勾選框的統一渲染工具。
 */
export const DEFAULT_CATEGORY = "推薦";
export const FALLBACK_CATEGORIES = Object.freeze(["娛樂", "運動", "服飾", "彩妝", "電子"]);

let cachedCategoriesPromise = null;

/**
 * 清洗種類清單：過濾非字串與空白、排除預設全站分類（「推薦」）、保序去重。
 * 若無任何有效項目則回退 FALLBACK_CATEGORIES。
 */
export function normalizeCategories(raw) {
  if (!Array.isArray(raw)) {
    return [...FALLBACK_CATEGORIES];
  }
  const unique = [];
  const seen = new Set();
  for (const item of raw) {
    if (typeof item !== "string") continue;
    const trimmed = item.trim();
    if (!trimmed || trimmed === DEFAULT_CATEGORY || seen.has(trimmed)) continue;
    seen.add(trimmed);
    unique.push(trimmed);
  }
  return unique.length > 0 ? unique : [...FALLBACK_CATEGORIES];
}

/**
 * 清除快取（主要供單元測試重設狀態使用）。
 */
export function resetCategoryCache() {
  cachedCategoriesPromise = null;
}

/**
 * 向後端取得商品種類清單，具備單頁快取與失敗自動回退機制。
 */
export async function fetchProductCategories({ forceRefresh = false } = {}) {
  if (!forceRefresh && cachedCategoriesPromise) {
    return cachedCategoriesPromise;
  }

  const pending = (async () => {
    if (typeof fetch !== "function") {
      return [...FALLBACK_CATEGORIES];
    }
    try {
      const response = await fetch("/api/products/categories", {
        credentials: "same-origin",
        cache: "no-cache",
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      const data = await response.json();
      return normalizeCategories(data);
    } catch {
      // 失敗時清掉快取，讓後續操作有機會重試
      cachedCategoriesPromise = null;
      return [...FALLBACK_CATEGORIES];
    }
  })();

  cachedCategoriesPromise = pending;
  return pending;
}

/**
 * 安全渲染首頁左側商品分類導覽項目。
 */
export function renderCategorySidebar(listEl, categories) {
  if (!listEl) return;
  const items = normalizeCategories(categories);
  const doc = listEl.ownerDocument || document;
  const fragment = doc.createDocumentFragment();

  for (const category of items) {
    const li = doc.createElement("li");
    li.className = "nav-items";

    const link = doc.createElement("a");
    link.href = "#";
    link.className = "nav-link active";
    link.dataset.category = category;
    link.textContent = category;

    li.appendChild(link);
    fragment.appendChild(li);
  }

  listEl.replaceChildren(fragment);
}

/**
 * 安全渲染商品標籤複選按鈕群組（刊登頁與編輯彈窗共用）。
 */
export function renderCategoryCheckboxes(
  containerEl,
  categories,
  { inputName, idPrefix, selectedTags = [], preserveUnknownSelected = false } = {},
) {
  if (!containerEl) return;
  const base = normalizeCategories(categories);
  const selectedList = Array.isArray(selectedTags) ? selectedTags : [];
  const selectedSet = new Set(selectedList);

  const items = [...base];
  if (preserveUnknownSelected) {
    const known = new Set(items);
    for (const tag of selectedList) {
      if (typeof tag !== "string") continue;
      const trimmed = tag.trim();
      if (!trimmed || trimmed === DEFAULT_CATEGORY || known.has(trimmed)) continue;
      known.add(trimmed);
      items.push(trimmed);
    }
  }

  const doc = containerEl.ownerDocument || document;
  const fragment = doc.createDocumentFragment();

  items.forEach((category, index) => {
    const inputId = `${idPrefix}-${index}`;

    const input = doc.createElement("input");
    input.type = "checkbox";
    input.className = "btn-check";
    input.name = inputName;
    input.id = inputId;
    input.value = category;
    input.autocomplete = "off";
    input.checked = selectedSet.has(category);

    const label = doc.createElement("label");
    label.className = "btn btn-outline-secondary btn-sm";
    label.htmlFor = inputId;
    label.textContent = category;

    fragment.appendChild(input);
    fragment.appendChild(label);
  });

  containerEl.replaceChildren(fragment);
}
