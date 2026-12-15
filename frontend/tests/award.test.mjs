import test from 'node:test';
import assert from 'node:assert/strict';
import { request } from '../javascripts/product/awardFields.mjs';

const quote = { price:500, fees:{meet:0, post:60} };
test('得標下單只送出確認價與所選方式的配送資訊', () => {
  const body = request(quote, 'meet', {meetingPlace:' 海大 ', meetingTime:'2026-12-30T12:00', buyerId:99, items:['a']});
  assert.deepEqual(body, {shippingCode:'meet', confirmedUnitPrice:500, confirmedShippingFee:0,
    shippingInfo:{meetingPlace:'海大', meetingTime:'2026-12-30T12:00'}});
});
test('不提供未設定的配送方式或不完整地址', () => {
  assert.throws(() => request(quote, 'seven', {}));
  assert.throws(() => request(quote, 'post', {address:' '}));
});
