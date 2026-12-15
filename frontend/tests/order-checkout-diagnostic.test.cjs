const test = require('node:test');
const assert = require('node:assert/strict');
const mod = import('../javascripts/mainArea/orderCheckoutRequest.js');
const req = () => ({groups:[{shippingCode:'family', items:[{productId:'item-1',quantity:2}],shippingInfo:{recipientName:'測試',phone:'0900000000',storeName:'店',storeCode:'123',storeAddress:'址'}}]});
const preview = () => ({totalAmount:160,groups:[{sellerId:1,shippingCode:'family',items:[{productId:'item-1',unitPrice:50,quantity:2}],subtotal:100,shippingFee:60,totalAmount:160}]});
test('正確預覽不被阻擋', async () => {const {buildConfirmedCreateOrderRequest:f}=await mod; assert.equal(f(req(),preview()).groups[0].items[0].confirmedUnitPrice,50)});
test('後端預覽缺 items 時指出確切問題', async () => {const {buildConfirmedCreateOrderRequest:f}=await mod;const p=preview();delete p.groups[0].items;assert.throws(()=>f(req(),p),/預覽缺少 items/)});
test('配送方式不同時指出確切問題', async () => {const {buildConfirmedCreateOrderRequest:f}=await mod;const p=preview();p.groups[0].shippingCode='seven';assert.throws(()=>f(req(),p),/配送方式不一致/)});
test('商品筆數不同時指出確切問題', async () => {const {buildConfirmedCreateOrderRequest:f}=await mod;const p=preview();p.groups[0].items.push({productId:'item-2',unitPrice:10,quantity:1});assert.throws(()=>f(req(),p),/商品筆數不一致/)});
