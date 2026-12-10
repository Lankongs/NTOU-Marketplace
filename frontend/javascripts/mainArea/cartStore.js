
/**
 * 購物車暫存資料管理。
 *
 * 目前購物車使用 sessionStorage。
 * 商品資訊與庫存最終應以後端為準。
 */

// ==========================================
// 1. 儲存位置
// ==========================================

const CART_KEY = 'ntou_marketplace_cart_v1';
const PRODUCT_KEY = 'ntou_marketplace_cards';
const DEFAULT_VARIANT = 'default';

function readArray(key) {
    try {
        const value = JSON.parse(
            sessionStorage.getItem(key) || '[]'
        );

        return Array.isArray(value) ? value : [];
    } catch {
        return [];
    }
}

function writeCart(items) {
    sessionStorage.setItem(
        CART_KEY,
        JSON.stringify(items)
    );
}

// ==========================================
// 2. 取得商品與購物車資料
// ==========================================

export function getCart() {
    return readArray(CART_KEY);
}

export function getProducts() {
    return readArray(PRODUCT_KEY);
}

/**
 * 同一個商品與規格，使用同一個識別值。
 */
export function itemKey(
    id,
    variant = DEFAULT_VARIANT
) {
    return JSON.stringify([
        String(id),
        String(variant || DEFAULT_VARIANT)
    ]);
}

// ==========================================
// 3. 加入購物車
// ==========================================

export function addToCart(
    product,
    qty = 1,
    variant = DEFAULT_VARIANT
) {
    if (
        !product ||
        product.id === undefined ||
        product.id === null
    ) {
        throw new Error('商品資料不完整');
    }

    if (product.type !== 'direct') {
        throw new Error(
            '只有直購商品可以加入購物車'
        );
    }

    if (product.status === 'delisted') {
        throw new Error(
            '已下架商品不可加入購物車'
        );
    }

    if (product.status === 'sold') {
        throw new Error(
            '已售完商品不可加入購物車'
        );
    }

    const stock = Math.max(
        0,
        Math.floor(Number(product.quantity) || 0)
    );

    if (stock === 0) {
        throw new Error('商品已售完');
    }

    const amount = Math.floor(Number(qty));

    if (
        !Number.isFinite(amount) ||
        amount <= 0
    ) {
        throw new Error('請輸入有效數量');
    }

    const items = getCart();
    const key = itemKey(product.id, variant);

    const existing = items.find(
        item =>
            itemKey(
                item.productId,
                item.variant
            ) === key
    );

    const originalQty = existing
        ? existing.qty
        : 0;

    const newQty = Math.min(
        stock,
        originalQty + amount
    );

    if (existing) {
        existing.qty = newQty;
    } else {
        items.push({
            productId: String(product.id),
            variant: String(
                variant || DEFAULT_VARIANT
            ),
            qty: newQty,

            // 商品快照只供畫面顯示，
            // 真實價格仍須由後端決定。
            snapshot: {
                name:
                    product.name ||
                    '未命名商品',

                image:
                    product.image ||
                    '',

                price:
                    Number(product.price) || 0,

                sellerId: String(
                    product.sellerId ||
                    product.seller?.id ||
                    'unknown'
                ),

                sellerName:
                    product.sellerName ||
                    product.seller?.name ||
                    '賣家資訊待補'
            }
        });
    }

    writeCart(items);

    return {
        qty: newQty,
        clamped: originalQty + amount > stock
    };
}

// ==========================================
// 4. 調整數量與刪除購物車商品
// ==========================================

export function updateCartQuantity(
    productId,
    variant,
    qty
) {
    const items = getCart();

    const index = items.findIndex(
        item =>
            itemKey(
                item.productId,
                item.variant
            ) === itemKey(
                productId,
                variant
            )
    );

    if (index < 0) {
        return;
    }

    const amount = Number(qty);

    if (
        !Number.isInteger(amount) ||
        amount < 0
    ) {
        throw new Error(
            '數量必須是非負整數'
        );
    }

    if (amount === 0) {
        items.splice(index, 1);
    } else {
        items[index].qty = amount;
    }

    writeCart(items);
}

export function removeCartItem(
    productId,
    variant
) {
    updateCartQuantity(
        productId,
        variant,
        0
    );
}

// ==========================================
// 5. 同步商品庫存
// ==========================================

export function syncCartWithCatalog(
    products = getProducts()
) {
    const byId = new Map(
        products.map(
            product => [
                String(product.id),
                product
            ]
        )
    );

    const items = getCart();
    const warnings = [];
    let changed = false;

    for (const item of items) {
        const product = byId.get(
            String(item.productId)
        );

        if (!product) {
            continue;
        }

        const stock = Math.max(
            0,
            Math.floor(
                Number(product.quantity) || 0
            )
        );

        if (
            stock > 0 &&
            item.qty > stock
        ) {
            item.qty = stock;
            changed = true;

            warnings.push(
                `「${product.name || '商品'}」` +
                `庫存變動，數量已調整為 ${stock} 件`
            );
        }
    }

    if (changed) {
        writeCart(items);
    }

    return {
        items,
        products: byId,
        warnings
    };
}

// ==========================================
// 6. 新增：正式訂單成功後清理購物車
// ==========================================

/**
 * 根據本次已成功購買的商品與數量，
 * 扣除購物車中的對應項目。
 *
 * purchasedItems 格式：
 *
 * [
 *   {
 *     productId: "product-001",
 *     variant: "default",
 *     quantity: 2
 *   }
 * ]
 *
 * 注意：
 * 1. 只能在後端確認建立訂單成功後呼叫。
 * 2. 不會修改商品資料庫或真正的庫存。
 * 3. 不會清空未購買的商品。
 * 4. 檢查全部通過後，才一次寫入購物車。
 */
export function removePurchasedCartItems(
    purchasedItems
) {
    if (
        !Array.isArray(purchasedItems) ||
        purchasedItems.length === 0
    ) {
        throw new Error(
            '缺少已購買商品資料'
        );
    }

    const purchasedQuantities = new Map();

    // 第一階段：整理已購買的商品與數量
    for (const item of purchasedItems) {
        if (
            !item ||
            typeof item !== 'object' ||
            typeof item.productId !== 'string' ||
            !item.productId.trim()
        ) {
            throw new Error(
                '已購買商品的 ID 不正確'
            );
        }

        const quantity = Number(item.quantity);

        if (
            !Number.isSafeInteger(quantity) ||
            quantity < 1
        ) {
            throw new Error(
                '已購買商品數量不正確'
            );
        }

        const key = itemKey(
            item.productId,
            item.variant || DEFAULT_VARIANT
        );

        const previous =
            purchasedQuantities.get(key) || 0;

        const total = previous + quantity;

        if (!Number.isSafeInteger(total)) {
            throw new Error(
                '已購買商品數量超過安全範圍'
            );
        }

        purchasedQuantities.set(
            key,
            total
        );
    }

    // 第二階段：取得目前購物車
    const cart = getCart();

    const cartByKey = new Map();

    for (const item of cart) {
        const key = itemKey(
            item.productId,
            item.variant
        );

        // 避免異常重複資料造成扣錯商品
        if (cartByKey.has(key)) {
            throw new Error(
                '購物車存在重複商品項目，請先重新整理'
            );
        }

        cartByKey.set(key, item);
    }

    // 第三階段：檢查能否安全清理
    // 若購物車已被其他操作改變，
    // 不要猜測該刪除哪些資料。
    for (
        const [key, quantity]
        of purchasedQuantities
    ) {
        const cartItem = cartByKey.get(key);

        if (!cartItem) {
            throw new Error(
                '購物車內容已變更，無法自動清理已購買商品'
            );
        }

        const currentQty = Number(
            cartItem.qty
        );

        if (
            !Number.isSafeInteger(currentQty) ||
            currentQty < quantity
        ) {
            throw new Error(
                '購物車商品數量已變更，無法安全清理'
            );
        }
    }

    // 第四階段：產生更新後的購物車
    // 此時尚未修改 sessionStorage
    const updatedCart = [];

    for (const item of cart) {
        const key = itemKey(
            item.productId,
            item.variant
        );

        const purchasedQty =
            purchasedQuantities.get(key) || 0;

        const remaining =
            Number(item.qty) - purchasedQty;

        if (purchasedQty === 0) {
            // 本次未購買的商品保留原樣
            updatedCart.push(item);

        } else if (remaining > 0) {
            // 只扣掉本次購買的數量
            updatedCart.push({
                ...item,
                qty: remaining
            });

        }
        // 剩餘為 0 時，不放回購物車
    }

    // 第五階段：所有檢查通過後才一次寫入
    writeCart(updatedCart);

    return {
        removedQuantity: [
            ...purchasedQuantities.values()
        ].reduce(
            (total, quantity) =>
                total + quantity,
            0
        ),

        remainingItems: updatedCart.length
    };
}
