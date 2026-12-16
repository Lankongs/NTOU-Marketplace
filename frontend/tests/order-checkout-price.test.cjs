
const test = require('node:test');
const assert = require('node:assert/strict');

const modulePromise = import(
    '../javascripts/mainArea/orderCheckoutRequest.js'
);

function baseRequest() {
    return {
        groups: [{
            items: [{
                productId: 'book001',
                quantity: 2
            }],
            shippingCode: 'meet',
            shippingInfo: {
                meetingPlace: '海大圖書館',
                meetingTime: '2026-12-20 15:00'
            }
        }]
    };
}

function preview() {
    return {
        totalAmount: 600,
        groups: [{
            shippingCode: 'meet',
            shippingFee: 0,
            subtotal: 600,
            totalAmount: 600,
            items: [{
                productId: 'book001',
                quantity: 2,
                unitPrice: 300
            }]
        }]
    };
}

test('正常預覽產生完整的價格確認請求', async () => {
    const { buildConfirmedCreateOrderRequest } =
        await modulePromise;

    const request = baseRequest();
    const result = buildConfirmedCreateOrderRequest(
        request,
        preview()
    );

    assert.equal(
        result.groups[0].items[0].confirmedUnitPrice,
        300
    );
    assert.equal(
        result.groups[0].confirmedShippingFee,
        0
    );

    // 不應直接修改原始請求
    assert.equal(
        request.groups[0].items[0].confirmedUnitPrice,
        undefined
    );
});

test('缺少商品單價必須拒絕', async () => {
    const { buildConfirmedCreateOrderRequest } =
        await modulePromise;

    const data = preview();
    delete data.groups[0].items[0].unitPrice;

    assert.throws(() =>
        buildConfirmedCreateOrderRequest(
            baseRequest(), data
        )
    );
});

test('缺少運費必須拒絕', async () => {
    const { buildConfirmedCreateOrderRequest } =
        await modulePromise;

    const data = preview();
    delete data.groups[0].shippingFee;

    assert.throws(() =>
        buildConfirmedCreateOrderRequest(
            baseRequest(), data
        )
    );
});

test('商品數量不一致必須拒絕', async () => {
    const { buildConfirmedCreateOrderRequest } =
        await modulePromise;

    const data = preview();
    data.groups[0].items[0].quantity = 3;

    assert.throws(() =>
        buildConfirmedCreateOrderRequest(
            baseRequest(), data
        )
    );
});

test('預覽總額不一致必須拒絕', async () => {
    const { buildConfirmedCreateOrderRequest } =
        await modulePromise;

    const data = preview();
    data.totalAmount = 999;

    assert.throws(() =>
        buildConfirmedCreateOrderRequest(
            baseRequest(), data
        )
    );
});

test('UUID 重試時單價變動必須拒絕', async () => {
    const {
        buildConfirmedCreateOrderRequest,
        assertConfirmedPricesUnchanged
    } = await modulePromise;

    const original = buildConfirmedCreateOrderRequest(
        baseRequest(), preview()
    );

    const latest = preview();
    latest.groups[0].items[0].unitPrice = 320;
    latest.groups[0].subtotal = 640;
    latest.groups[0].totalAmount = 640;
    latest.totalAmount = 640;

    assert.throws(() =>
        assertConfirmedPricesUnchanged(original, latest)
    );
});

test('總額相同但商品與運費不同也要拒絕', async () => {
    const {
        buildConfirmedCreateOrderRequest,
        assertConfirmedPricesUnchanged
    } = await modulePromise;

    const oldPreview = preview();
    oldPreview.groups[0].shippingFee = 60;
    oldPreview.groups[0].totalAmount = 660;
    oldPreview.totalAmount = 660;

    const original = buildConfirmedCreateOrderRequest(
        baseRequest(), oldPreview
    );

    const latest = preview();
    latest.groups[0].items[0].unitPrice = 330;
    latest.groups[0].subtotal = 660;
    latest.groups[0].totalAmount = 660;
    latest.totalAmount = 660;

    assert.throws(() =>
        assertConfirmedPricesUnchanged(original, latest)
    );
});

test('UUID 重試時價格相同可以通過驗證', async () => {
    const {
        buildConfirmedCreateOrderRequest,
        assertConfirmedPricesUnchanged
    } = await modulePromise;

    const original = buildConfirmedCreateOrderRequest(
        baseRequest(), preview()
    );

    assert.equal(
        assertConfirmedPricesUnchanged(original, preview()),
        true
    );
});
