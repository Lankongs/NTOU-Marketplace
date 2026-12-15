const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname, '../javascripts/mainArea/checkout.js'), 'utf8');

test('未確認 UUID 的狀態查詢取代確認訂單按鈕', () => {
  assert.match(source, /submit\.insertAdjacentElement\('afterend', recheckButton\)/);
  assert.match(source, /recheckButton\.textContent = '重新確認訂單狀態'/);
  assert.match(source, /submit\.hidden = hasPendingAttempt/);
  assert.match(source, /recheckButton\.hidden = !hasPendingAttempt \|\| checkoutCompleted/);
  assert.match(source, /hasPendingAttempt = !isDemo && hasUnconfirmedCheckout\(\)/);
});

test('狀態查詢仍使用原本的 UUID 和價格檢查', () => {
  assert.match(source, /fetchCheckoutSubmissionStatus\(\s*saved\.requestKey/);
  assert.match(source, /assertConfirmedPricesUnchanged\(\s*originalRequest/);
  assert.match(source, /createOrder\(\s*originalRequest,\s*saved\.requestKey/);
});
