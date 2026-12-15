
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const source = fs.readFileSync(
    path.join(__dirname, '../javascripts/mainArea/checkout.js'),
    'utf8'
);

// 擷取真正的查詢與安全重試程式
const start = source.indexOf(
    'async function checkPreviousSubmission()'
);
const end = source.indexOf(
    '// 15. 點擊確認結帳',
    start
);

assert.ok(start >= 0 && end > start, '找不到恢復程式區塊');

const nextSection = source.lastIndexOf(
    '// ==========================================',
    end
);
const recoveryCode = source.slice(start, nextSection);

const UUID = '550e8400-e29b-41d4-a716-446655440000';

const requestBody = {
    groups: [{
            items: [{
                    productId: "book001",
                    quantity: 2,
                    confirmedUnitPrice: 300
                }],
            shippingCode: "meet",
            shippingInfo: {},
            confirmedShippingFee: 0
        }]
};

function fixture(options = {}) {
    const data = new Map();
    const savedRequest = options.savedRequest ?? requestBody;

    data.set('ntou_checkout_attempt_v1', JSON.stringify({
        requestKey: UUID,
        buyerId: '100',
        requestJson: JSON.stringify(savedRequest),
        startedAt: options.startedAt ?? Date.now()
    }));

    let postCount = 0;
    let queryCount = 0;
    let previewCount = 0;
    let confirmCount = 0;
    let cancelCount = 0;

    const navigations = [];
    const notices = [];

    let clickHandler;

    const button = {
        disabled: false,
        addEventListener(event, handler) {
            if (event === 'click') clickHandler = handler;
        }
    };

    const sessionStorage = {
        getItem: key => data.get(key) ?? null,
        setItem: (key, value) => data.set(key, value),
        removeItem: key => data.delete(key)
    };

    const context = vm.createContext({
        sessionStorage,
        recheckButton: button,
        console,

        window: {
            confirm: () => {
                confirmCount++;
                return options.confirm ?? true;
            },
            location: {
                assign: url => navigations.push(url)
            }
        },

        api: async () => ({
            user: { id: options.buyerId ?? 100 }
        }),

        fetchCheckoutSubmissionStatus: async key => {
            assert.equal(key, UUID);
            queryCount++;

            if (options.queryError) {
                throw options.queryError;
            }

            return options.queryResult ?? {
                status: 'processing',
                orderIds: []
            };
        },

        abandonCheckoutSubmission: async key => {
            assert.equal(key, UUID);
            cancelCount++;
            if (options.cancelError) throw options.cancelError;
            return options.cancelResult ?? { status: 'cancelled' };
        },
        invalidateOfficialPreview: () => {},
        // 這組測試只驗證 UUID 恢復流程。
        // 真正的價格比對由 order-checkout-price.test.cjs 測試。
        assertConfirmedPricesUnchanged: () => true,
        fetchCheckoutPreview: async body => {
            previewCount++;
        
            assert.deepEqual(
                JSON.parse(JSON.stringify(body)),
                requestBody
            );
        
            return {
                totalAmount: 600,
                groups: [{
                    shippingCode: "meet",
                    shippingFee: 0,
                    subtotal: 600,
                    totalAmount: 600,
                    items: [{
                        productId: "book001",
                        quantity: 2,
                        unitPrice: 300
                    }]
                }]
            };
        },


        createOrder: async (body, key) => {
            postCount++;
            assert.equal(key, UUID);
            assert.deepEqual(
                JSON.parse(JSON.stringify(body)),
                requestBody
            );

            return options.createOrderResult ??
                [{ id: 'order-001' }];
        },

        showNotice: (message, type) => {
            notices.push({ message, type });
        },

        money: amount => `NT$${amount}`,
        updateSummary: () => {}
    });

    vm.runInContext(`
        const CHECKOUT_ATTEMPT_KEY =
            'ntou_checkout_attempt_v1';

        let lastSubmissionNotFound = false;
        let checkoutCompleted = false;
        const ENABLE_UUID_ABANDONMENT = ${options.autoMode ? 'true' : 'false'};
        let automaticRecoveryInFlight = false;
        const UUID_AUTO_CANCEL_AFTER_MS = 60000;

        ${recoveryCode}
    `, context);

    return {
        click: () => clickHandler(),
        storage: sessionStorage,
        notices,
        navigations,
        check: () => vm.runInContext('checkPreviousSubmission()', context),
        get cancelCount() { return cancelCount; },
        get postCount() { return postCount; },
        get queryCount() { return queryCount; },
        get previewCount() { return previewCount; },
        get confirmCount() { return confirmCount; }
    };
}

// 1. 已完成的訂單不應重新下單
test('已完成訂單：找回結果，不重複 POST', async () => {
    const app = fixture({
        queryResult: {
            status: 'completed',
            orderIds: ['order-001']
        }
    });

    await app.click();

    assert.equal(app.postCount, 0);
    assert.equal(
        app.storage.getItem('ntou_checkout_attempt_v1'),
        null
    );
    assert.equal(app.navigations.length, 1);
});

// 2. 網路錯誤不應重新下單
test('查詢網路錯誤：保留 UUID，不重送', async () => {
    const app = fixture({
        queryError: new Error('Network Error')
    });

    await app.click();

    assert.equal(app.postCount, 0);
    assert.ok(
        app.storage.getItem('ntou_checkout_attempt_v1')
    );
});

// 3. 查詢 404，但使用者取消
test('404 且取消：不 POST，保留 UUID', async () => {
    const error = new Error('Not Found');
    error.status = 404;

    const app = fixture({
        queryError: error,
        confirm: false
    });

    await app.click();

    assert.equal(app.postCount, 0);
    assert.equal(app.confirmCount, 1);
    assert.ok(
        app.storage.getItem('ntou_checkout_attempt_v1')
    );
});

// 4. 查詢 404，使用原 UUID 重試
test('404 且確認：沿用原 UUID 安全重試', async () => {
    const error = new Error('Not Found');
    error.status = 404;

    const app = fixture({
        queryError: error,
        confirm: true
    });

    await app.click();

    assert.equal(app.postCount, 1);
    assert.equal(app.previewCount, 1);
    assert.equal(
        app.storage.getItem('ntou_checkout_attempt_v1'),
        null
    );
    assert.equal(app.navigations.length, 1);
});

// 5. 連續點擊不能重複送出
test('連續點擊：只允許一次重試', async () => {
    const error = new Error('Not Found');
    error.status = 404;

    const app = fixture({
        queryError: error,
        confirm: true
    });

    await Promise.all([
        app.click(),
        app.click()
    ]);

    assert.equal(app.postCount, 1);
});


test('舊 UUID 缺少確認價格時，不允許重送', async () => {
    const error = new Error('Not Found');
    error.status = 404;

    // 模擬舊版請求，沒有確認價格
    const oldRequest = {
        groups: [{
            items: [{
                productId: 'book001',
                quantity: 2
            }],
            shippingCode: 'meet',
            shippingInfo: {}
        }]
    };

    const app = fixture({
        savedRequest: oldRequest,
        queryError: error,
        confirm: true
    });

    await app.click();

    // 不可以重新建立訂單
    assert.equal(app.postCount, 0);

    // 不應重新進行可用於重送的預覽流程
    assert.equal(app.previewCount, 0);

    // 舊 UUID 必須保留
    const saved = JSON.parse(
        app.storage.getItem('ntou_checkout_attempt_v1')
    );

    assert.equal(
        saved.requestKey,
        UUID
    );

    // 保留原始請求，不可偷偷補上新價格
    assert.deepEqual(
        JSON.parse(saved.requestJson),
        oldRequest
    );
});

// 後端明確確認 UUID 註銷後，才允許清除本機提交紀錄。
test('後端回報 cancelled：清除舊 UUID，不送出訂單', async () => {
    const app = fixture({
        queryResult: { status: 'cancelled', orderIds: [] }
    });
    await app.click();
    assert.equal(app.postCount, 0);
    assert.equal(app.storage.getItem('ntou_checkout_attempt_v1'), null);
});

// 自動逾時取消：只有後端明確回傳 cancelled 才清除本機 UUID。
test('自動恢復：逾時 pending 且取消成功才清除 UUID', async () => {
    const app = fixture({
        autoMode: true,
        startedAt: Date.now() - 120_000,
        queryResult: { status: 'pending', orderIds: [] }
    });
    await app.check();
    assert.equal(app.cancelCount, 1);
    assert.equal(app.storage.getItem('ntou_checkout_attempt_v1'), null);
    assert.equal(app.postCount, 0);
});

test('自動恢復：取消競態 409 必須保留 UUID', async () => {
    const conflict = new Error('transaction write conflict');
    conflict.status = 409;
    const app = fixture({
        autoMode: true,
        startedAt: Date.now() - 120_000,
        queryResult: { status: 'pending', orderIds: [] },
        cancelError: conflict
    });
    await app.check();
    assert.equal(app.cancelCount, 1);
    assert.ok(app.storage.getItem('ntou_checkout_attempt_v1'));
});

test('自動恢復：未達逾時門檻不可取消', async () => {
    const app = fixture({
        autoMode: true,
        startedAt: Date.now(),
        queryResult: { status: 'pending', orderIds: [] }
    });
    await app.check();
    assert.equal(app.cancelCount, 0);
    assert.ok(app.storage.getItem('ntou_checkout_attempt_v1'));
});

test('自動恢復：逾時 404 由取消端點建立墓碑', async () => {
    const notFound = new Error('not found');
    notFound.status = 404;
    const app = fixture({
        autoMode: true,
        startedAt: Date.now() - 120_000,
        queryError: notFound
    });
    await app.check();
    assert.equal(app.cancelCount, 1);
    assert.equal(app.storage.getItem('ntou_checkout_attempt_v1'), null);
    assert.equal(app.postCount, 0);
});
