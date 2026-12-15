
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { randomUUID } = require('node:crypto');

const checkoutPath = path.join(
    __dirname,
    '../javascripts/mainArea/checkout.js'
);

const source = fs.readFileSync(checkoutPath, 'utf8');

// 從真正的 checkout.js 取得 UUID 函式
const start = source.indexOf(
    'function getOrCreateCheckoutAttempt('
);

const end = source.indexOf(
    '// ==========================================',
    start
);

assert.ok(start >= 0 && end > start,
    '找不到 UUID 函式，請檢查 checkout.js'
);

const functionCode = source.slice(start, end);

// 建立假的 sessionStorage
function createStorage() {
    const data = new Map();

    return {
        getItem(key) {
            return data.has(key) ? data.get(key) : null;
        },
        setItem(key, value) {
            data.set(key, String(value));
        },
        removeItem(key) {
            data.delete(key);
        }
    };
}

// 建立隔離的 UUID 測試環境
function createEnvironment(storage = createStorage()) {
    const context = vm.createContext({
        sessionStorage: storage,
        crypto: { randomUUID }
    });

    const getOrCreate = vm.runInContext(
        `
        const CHECKOUT_ATTEMPT_KEY =
            'ntou_checkout_attempt_v1';

        ${functionCode}

        getOrCreateCheckoutAttempt;
        `,
        context
    );

    return { getOrCreate, storage };
}

const requestBody = {
    items: [{ productId: 'product-001', quantity: 1 }],
    shipping: 'meet'
};

// 測試 1：第一次結帳產生 UUID
test('第一次下單應產生並保存 UUID', () => {
    const { getOrCreate, storage } = createEnvironment();

    const uuid = getOrCreate(requestBody, 'buyer-001');

    assert.match(
        uuid,
        /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
    );

    const saved = JSON.parse(
        storage.getItem('ntou_checkout_attempt_v1')
    );

    assert.equal(saved.requestKey, uuid);
    assert.equal(saved.buyerId, 'buyer-001');
});

// 測試 2：相同結帳內容重試
test('相同請求應沿用原本 UUID', () => {
    const { getOrCreate } = createEnvironment();

    const first = getOrCreate(requestBody, 'buyer-001');
    const second = getOrCreate(requestBody, 'buyer-001');

    assert.equal(first, second);
});

// 測試 3：不同買家不能沿用 UUID
test('不同買家應阻止重試', () => {
    const { getOrCreate } = createEnvironment();

    getOrCreate(requestBody, 'buyer-001');

    assert.throws(() => {
        getOrCreate(requestBody, 'buyer-002');
    });
});

// 測試 4：修改結帳內容不能直接重試
test('修改結帳內容應阻止重試', () => {
    const { getOrCreate } = createEnvironment();

    getOrCreate(requestBody, 'buyer-001');

    const changedBody = {
        items: [{ productId: 'product-001', quantity: 2 }],
        shipping: 'meet'
    };

    assert.throws(() => {
        getOrCreate(changedBody, 'buyer-001');
    });
});

// 測試 5：模擬重新載入頁面
test('重新載入後仍能使用相同 UUID', () => {
    const storage = createStorage();

    const firstPage = createEnvironment(storage);
    const originalUUID = firstPage.getOrCreate(
        requestBody,
        'buyer-001'
    );

    // 模擬重新建立 JS 執行環境，
    // 但保留同一個分頁的 sessionStorage
    const reloadedPage = createEnvironment(storage);

    const recoveredUUID = reloadedPage.getOrCreate(
        requestBody,
        'buyer-001'
    );

    assert.equal(recoveredUUID, originalUUID);
});
