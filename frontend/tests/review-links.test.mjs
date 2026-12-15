import test from 'node:test';
import assert from 'node:assert/strict';
import { canOpenNotificationOrder, getNotificationOrderUrl } from '../javascripts/notification/notificationOrderLink.js';

test('得標通知直接結帳，不進購物車', () => {
    const won = { type: 'AUCTION_WON', targetType: 'PRODUCT', targetId: 'a&b' };
    assert.equal(canOpenNotificationOrder(won), true);
    assert.equal(getNotificationOrderUrl(won), './checkout.html?auction=a%26b');
    assert.equal(getNotificationOrderUrl({...won, type:'AUCTION_ENDED'}), null);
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
