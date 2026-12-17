import {test} from 'node:test';
import assert from 'node:assert/strict';
import {deliverySummary} from '../javascripts/mainArea/deliverySummary.js';
import {canNotifyArrival, remaining, receiptNotice} from '../javascripts/mainArea/receipt.js';
import {normalizePurchaseOrders} from '../javascripts/mainArea/orderPurchaseAdapter.js';
import {normalizeSalesOrder} from '../javascripts/mainArea/orderSalesAdapter.js';
const parcel = {id:'test123',status:'processing',paymentStatus:'paid',shipmentStatus:'shipped',
  shippingCode:'family',tracingNumber:'987',inventoryAdjusted:true,inventoryRestored:false,
  items:[{productId:'p',name:'畫冊',unitPrice:12,quantity:1}]};
test('僅已收款、已寄件且有物流碼的正式宅配或超商單能通知',()=>{
  for(const shippingCode of ['post','family','seven']) assert.ok(canNotifyArrival(normalizeSalesOrder({...parcel,shippingCode})));
  const ok=normalizeSalesOrder(parcel);
  for(const patch of [{shippingCode:'meet'},{status:'completed'},{paymentStatus:'unpaid'},
    {shipmentStatus:'pending'},{trackingNumber:' '},{source:'checkout-preview'},{receiptBlocked:true},
    {cancelStatus:'pending'},{inventoryRestored:true},{receiptPausedAt:'today'},{arrivalNotifiedAt:'today'}])
      assert.equal(canNotifyArrival({...ok,...patch}),false,JSON.stringify(patch));
});
test('買賣雙方看到同一期限，無法重發，舉報與自動完成提示分開',()=>{
  const raw={...parcel,arrivalNotifiedAt:'2026-03-01T08:00:00Z',autoCompleteAt:'2026-03-08T08:00:00Z'};
  const seller=normalizeSalesOrder(raw),buyer=normalizePurchaseOrders([raw])[0];
  assert.equal(receiptNotice(seller),receiptNotice(buyer));
  assert.match(receiptNotice(seller),/台灣時間/);
  assert.ok(!canNotifyArrival(seller));
  assert.match(receiptNotice({...buyer,receiptPausedAt:raw.arrivalNotifiedAt}),/暫停/);
  assert.match(receiptNotice({...buyer,receiptBlocked:true}),/停止/);
  assert.match(receiptNotice({...buyer,status:'completed',completedAutomatically:true}),/自動完成/);
  assert.equal(receiptNotice({...seller,status:'completed'}),'');
});
test('七天及到期邊界',()=>{
  assert.match(remaining(604800000,0),/7 天 0 小時 0 分/);
  assert.match(remaining(1,0),/1 分/);
  assert.match(remaining(0,0),/等待系統/);
});
test('多賣家混合配送，門市只顯示摘要，郵寄及面交完整',()=>{
  const shippingInfo={recipientName:'小海',phone:'0900000000',postalCode:'202',address:'基隆市中正路 1 號',
      storeName:'海洋',storeCode:'876',storeAddress:'門市地址',meetingPlace:'圖書館',meetingTime:'2026-12-21T12:30'};
  assert.deepEqual(['family','post','seven','meet'].map(shippingCode=>deliverySummary({shippingCode,shippingInfo})),[
    ['全家 海洋門市'],['郵寄','收件人：小海','聯絡電話：0900000000','收件地址：202 基隆市中正路 1 號'],
    ['7-ELEVEN 海洋門市'],['校內面交','面交地點：圖書館','面交時間：2026-12-21 12:30']]);
});
test('門市名稱不重複加上品牌或門市',()=>{
  assert.deepEqual(deliverySummary({shippingCode:'family',shippingInfo:{storeName:'全家海洋門市'}}),['全家海洋門市']);
});
test('通知到貨先拿 CSRF，再將賣家確認送到正確訂單，不由前端指定期限',async t=>{
  const {notifyArrival} = await import('../javascripts/mainArea/orderApi.js');
  const calls=[];
  const old=globalThis.fetch;
  t.after(()=>{globalThis.fetch=old});
  globalThis.fetch=async (url,opts)=>{
    calls.push([url,opts]);
    return {ok:true,json:async()=>calls.length===1?{headerName:'X-CSRF',token:'sample'}:{id:'A 1'}};
  };
  assert.throws(()=>notifyArrival(' '));
  await notifyArrival('A 1');
  assert.equal(calls.length,2);
  assert.equal(calls[0][0],'/api/auth/csrf');
  assert.equal(calls[1][0],'/api/orders/A%201/notify-arrival');
  assert.equal(calls[1][1].method,'POST');
  assert.equal(calls[1][1].headers['X-CSRF'],'sample');
  assert.deepEqual(JSON.parse(calls[1][1].body),{receiptVerified:true});
});

test('面交先收款、再交付並立即完成，超商與郵寄維持處理中', async t=>{
  const {applyPreviewAction}=await import('../javascripts/mainArea/orderPreviewStore.js');
  const orders=['meet','seven','post','family'].map(code=>({id:code,shippingCode:code,items:[],
    status:'processing',paymentStatus:'unpaid',shipmentStatus:'pending'}));
  let store=JSON.stringify(orders);
  globalThis.sessionStorage={getItem:()=>store,setItem:(_,v)=>{store=v}};
  globalThis.window={dispatchEvent(){}};
  t.after(()=>{delete globalThis.window;delete globalThis.sessionStorage});
  assert.throws(()=>applyPreviewAction('meet','seller','ship'),/收款/);
  for(const {id} of orders) {
    assert.equal(applyPreviewAction(id,'seller','payment').status,'processing');
    const result=applyPreviewAction(id,'seller','ship',{trackingNumber:'A123'});
    assert.equal(result.shipmentStatus,'shipped');
    if(id==='meet'){
      assert.equal(result.status,'completed');
      assert.ok(result.completedAt);
      assert.equal(result.completedAt,result.shippedAt);
      assert.throws(()=>applyPreviewAction(id,'seller','ship'));
      assert.throws(()=>applyPreviewAction(id,'buyer','complete',{confirmReceived:true}));
    } else assert.equal(result.status,'processing');
  }
});
