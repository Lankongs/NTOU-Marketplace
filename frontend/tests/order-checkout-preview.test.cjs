const test = require('node:test');
const assert = require('node:assert/strict');

const modulePromise = import('../javascripts/mainArea/orderCheckoutPreviewApi.js');
const requestModulePromise = import('../javascripts/mainArea/orderCheckoutRequest.js');

function makePreview() {
    return {
        totalAmount: 270,
        groups: [{
            sellerId: 7,
            shippingCode: 'family',
            shippingFee: 60,
            subtotal: 210,
            totalAmount: 270,
            items: [{ productId: 'book-1', unitPrice: 70, quantity: 3 }]
        }]
    };
}

test('正式預覽保留每件商品的單價、數量，並可產生確認價格請求', async () => {
    const { normalizeCheckoutPreview } = await modulePromise;
    const { buildConfirmedCreateOrderRequest } = await requestModulePromise;
    const result = normalizeCheckoutPreview(makePreview());
    assert.deepEqual(result.groups[0].items, [
        { productId: 'book-1', unitPrice: 70, quantity: 3 }
    ]);
    const confirmed = buildConfirmedCreateOrderRequest({groups:[{
        shippingCode:'family',
        shippingInfo:{recipientName:'測試',phone:'0900000000',storeName:'測試',storeCode:'123456',storeAddress:'測試'},
        items:[{ productId:'book-1', quantity:3 }]
    }]}, result);
    assert.equal(confirmed.groups[0].items[0].confirmedUnitPrice, 70);
    assert.equal(confirmed.groups[0].confirmedShippingFee, 60);
});

test('預覽缺少商品明細時拒絕，不能假裝資料一致', async () => {
    const { normalizeCheckoutPreview } = await modulePromise;
    const raw = makePreview();
    delete raw.groups[0].items;
    assert.throws(() => normalizeCheckoutPreview(raw), /缺少商品明細/);
});

test('預覽明細價格與小計不一致時拒絕', async () => {
    const { normalizeCheckoutPreview } = await modulePromise;
    const raw = makePreview();
    raw.groups[0].items[0].unitPrice = 80;
    assert.throws(() => normalizeCheckoutPreview(raw), /商品小計不一致/);
});
