const test = require('node:test');
const assert = require('node:assert/strict');
const model = import('../javascripts/report/model.mjs');

test('submit only a reference and evidence, with no member identity', async () => {
  const { submission } = await model;
  assert.deepEqual(submission('orderId',' o ','OTHER',' 文 ',' 證 '),
    {orderId:'o', violationType:'OTHER', description:'文', evidenceText:'證'});
  assert.throws(() => submission('reporterId','1','OTHER','文','證'));
  assert.throws(() => submission('productId','p','OTHER','文',' '));
});

test('review requires a public reason and restore binds the reviewed version', async () => {
  const { decision } = await model;
  assert.throws(() => decision('WARN',' '));
  assert.throws(() => decision('SUSPEND','A'.repeat(501)));
  assert.deepEqual(decision('RESTORE','確認',7), {reason:'確認',version:7});
  assert.deepEqual(decision('WARN','說明'), {decision:'WARN',reason:'說明'});
});

test('notification links isolate admin and member targets and retain order handling', async () => {
  const fs = require('node:fs');
  const src = fs.readFileSync(require.resolve('../javascripts/notification/notificationOrderLink.js'));
  const links = await import('data:text/javascript;base64,' + src.toString('base64'));
  assert.equal(links.getNotificationOrderUrl({targetType:'ADMIN_REPORT',targetId:'x&y'}),'./admin.html?case=x%26y');
  assert.equal(links.getNotificationOrderUrl({targetType:'REPORT'}),'./myReports.html');
  assert.equal(links.getNotificationOrderId({type:'ORDER_PLACED',targetType:'ORDER',targetId:'abc'}),'abc');
  assert.equal(links.canOpenNotificationOrder({type:'SYSTEM'}),false);
});
