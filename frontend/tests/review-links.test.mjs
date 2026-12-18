import test from 'node:test';
import assert from 'node:assert/strict';
import { orderNoticeText, canOpenNotificationOrder, getNotificationOrderUrl, openNotificationOrder } from '../javascripts/notification/notificationOrderLink.js';

test('聊天通知直接開啟傳送者對話，拒絕不合法的聊天目標', () => {
    const notice = { type: 'CHAT_MESSAGE', targetType: 'CHAT', targetId: '2', content: '收到新訊息' };
    assert.ok(canOpenNotificationOrder(notice));
    assert.equal(getNotificationOrderUrl(notice), './messages.html?peerId=2');
    assert.equal(orderNoticeText(notice).content, notice.content);
    for (const targetId of ['0', '-1', '2&peerId=3', '9007199254740992', '']) {
        assert.equal(canOpenNotificationOrder({ ...notice, targetId }), false);
    }
    const paths = [];
    globalThis.window = { location: { assign: path => paths.push(path) } };
    try {
        assert.equal(openNotificationOrder(notice), true);
        assert.deepEqual(paths, ['./messages.html?peerId=2']);
    } finally {
        delete globalThis.window;
    }
});

test('得標通知直接結帳，不進購物車', () => {
    const won = { type: 'AUCTION_WON', targetType: 'PRODUCT', targetId: 'a&b' };
    assert.equal(canOpenNotificationOrder(won), true);
    assert.equal(getNotificationOrderUrl(won), './checkout.html?auction=a%26b');
});

test('已下單的得標通知開啟該筆購買訂單', () => {
    globalThis.window = { location: { href: 'https://example.org/notifications.html' } };
    const notice = { type: 'AUCTION_WON', targetType: 'ORDER', targetId: 'order&1', content: '訂單已成立。' };
    assert.equal(canOpenNotificationOrder(notice), true);
    assert.equal(getNotificationOrderUrl(notice), 'https://example.org/selfPage.html?view=purchase&orderId=order%261');
    assert.equal(orderNoticeText(notice).content, '訂單已成立。');
});

test('競標通知開啟商品，舊版賣家通知移除結帳提示', () => {
    for (const type of ['BID_PLACED','BID_UPDATED','AUCTION_LOST','AUCTION_ENDED']) {
        const n = {type, targetType:'PRODUCT', targetId:'a&b'};
        assert.ok(canOpenNotificationOrder(n));
        assert.equal(getNotificationOrderUrl(n), './cardInfo.html?id=a%26b');
        assert.equal(getNotificationOrderUrl({...n,targetId:' '}), null);
    }
    assert.equal(orderNoticeText({type:'BID_PLACED', content:'你的商品「書」有新的出價，請直接前往結帳填寫配送資料。'}).content, '「書」有新出價。');
});

test('評價通知開啟對應頁籤，檢舉通知保留原路徑', () => {
    globalThis.window = { location: { href: 'https://example.org/notifications.html' } };
    for (const targetId of ['pending','received']) {
        const n = { targetType: 'REVIEW', targetId };
        assert.ok(canOpenNotificationOrder(n));
        assert.equal(getNotificationOrderUrl(n), 'https://example.org/selfPage.html?view=reviews&tab='+targetId);
    }
    assert.equal(getNotificationOrderUrl({targetType:'REPORT'}), './myReports.html');
    delete globalThis.window;
});
