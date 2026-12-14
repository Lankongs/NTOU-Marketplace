
import { api, post } from "../auth/api.js";
import { requestWithCsrf } from "../product/productApi.js";

const CART_API = "/api/cart";

// ==========================================
// 1. 取得目前登入會員的購物車
// ==========================================
export async function fetchCart() {
    return api(CART_API, {
        cache: "no-store"
    });
}

// ==========================================
// 2. 加入商品
// ==========================================
export async function addCartItem(productId, quantity) {
    return post(`${CART_API}/items`, {
        productId,
        quantity
    });
}

// ==========================================
// 3. 修改商品數量
// ==========================================
export async function updateCartItemQuantity(productId, quantity) {
    return requestWithCsrf(
        `${CART_API}/items/${encodeURIComponent(productId)}`,
        {
            method: "PUT",
            body: { quantity }
        }
    );
}

// ==========================================
// 4. 刪除商品
// ==========================================
export async function deleteCartItem(productId) {
    return requestWithCsrf(
        `${CART_API}/items/${encodeURIComponent(productId)}`,
        {
            method: "DELETE"
        }
    );
}
