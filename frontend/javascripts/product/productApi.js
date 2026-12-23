import { api, post } from "../auth/api.js";

const PRODUCTS_PATH = "/api/products";

/**
 * 帶 CSRF Token 發送修改型請求（POST / PUT / PATCH / DELETE），
 * 若遇 403 會自動重取 CSRF Token 重試一次；供後續編輯、上下架、刪除商品 API 共用。
 */
export async function requestWithCsrf(path, { method = "POST", body } = {}) {
  for (let attempt = 0; attempt < 2; attempt++) {
    const csrf = await api("/api/auth/csrf");
    const headers = { [csrf.headerName]: csrf.token };
    const options = {
      method,
      credentials: "same-origin",
      cache: "no-store",
      headers,
    };

    if (body !== undefined) {
      headers["Content-Type"] = "application/json";
      options.body = JSON.stringify(body);
    }

    const response = await fetch(path, options);
    if (response.status === 204) return null;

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
      const error = new Error(result?.message || `商品操作失敗（HTTP ${response.status}）。`);
      error.status = response.status;
      throw error;
    }
    return result;
  }

  throw new Error("驗證已失效，請重新整理後再試。");
}

/**
 * 查詢公開商品列表（GET /api/products），可選帶 keyword / type / tag / sort / status。
 */
export async function fetchProducts({ keyword, type, tag, sort, status } = {}) {
  const params = new URLSearchParams();
  if (keyword) params.set("keyword", keyword);
  if (type) params.set("type", type);
  if (tag) params.set("tag", tag);
  if (sort) params.set("sort", sort);
  if (status) params.set("status", status);

  const query = params.toString();
  const path = query ? `${PRODUCTS_PATH}?${query}` : PRODUCTS_PATH;
  const result = await api(path, { cache: "no-store" });
  if (!Array.isArray(result)) {
    throw new Error("後端商品資料格式錯誤。");
  }
  return result;
}

/**
 * 查詢目前登入會員在資料庫中的所有商品（GET /api/products/mine）。
 */
export async function fetchMyProducts() {
  const result = await api(`${PRODUCTS_PATH}/mine`, { cache: "no-store" });
  if (!Array.isArray(result)) {
    throw new Error("後端商品資料格式錯誤。");
  }
  return result;
}

/**
 * 查詢單筆商品詳細資料（GET /api/products/{id}）。
 */
export async function fetchProductById(id) {
  if (typeof id !== "string" || !id.trim()) {
    throw new Error("缺少商品 ID。");
  }
  const result = await api(`${PRODUCTS_PATH}/${encodeURIComponent(id.trim())}`, {
    cache: "no-store",
  });
  if (!result || typeof result !== "object" || Array.isArray(result)) {
    throw new Error("後端商品資料格式錯誤。");
  }
  return result;
}

/**
 * 刊登新商品（POST /api/products）。
 */
export async function createProduct(productData) {
  return post(PRODUCTS_PATH, productData);
}

/**
 * 更新既有直購商品（PUT /api/products/{id}）。
 */
export async function updateProduct(id, productData) {
  if (typeof id !== "string" || !id.trim()) {
    throw new Error("缺少商品 ID。");
  }
  return requestWithCsrf(`${PRODUCTS_PATH}/${encodeURIComponent(id.trim())}`, {
    method: "PUT",
    body: productData,
  });
}

/**
 * 下架商品（PATCH /api/products/{id}/delist）。
 */
export async function delistProduct(id) {
  if (typeof id !== "string" || !id.trim()) {
    throw new Error("缺少商品 ID。");
  }
  return requestWithCsrf(`${PRODUCTS_PATH}/${encodeURIComponent(id.trim())}/delist`, {
    method: "PATCH",
  });
}

/**
 * 重新上架商品（PATCH /api/products/{id}/relist）。
 */
export async function relistProduct(id) {
  if (typeof id !== "string" || !id.trim()) {
    throw new Error("缺少商品 ID。");
  }
  return requestWithCsrf(`${PRODUCTS_PATH}/${encodeURIComponent(id.trim())}/relist`, {
    method: "PATCH",
  });
}

/**
 * 刪除商品（DELETE /api/products/{id}）。
 */
export async function deleteProduct(id) {
  if (typeof id !== "string" || !id.trim()) {
    throw new Error("缺少商品 ID。");
  }
  return requestWithCsrf(`${PRODUCTS_PATH}/${encodeURIComponent(id.trim())}`, {
    method: "DELETE",
  });
}

/**
 * 對競標商品送出出價（POST /api/products/{id}/bids）。
 */
export async function placeBid(id, amount) {
  if (typeof id !== "string" || !id.trim()) {
    throw new Error("缺少商品 ID。");
  }
  return requestWithCsrf(`${PRODUCTS_PATH}/${encodeURIComponent(id.trim())}/bids`, {
    method: "POST",
    body: { amount },
  });
}
