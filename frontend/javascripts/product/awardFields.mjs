export const methods = {meet:'校內面交', seven:'7-ELEVEN 取貨', family:'全家取貨', post:'郵寄'};
const store = ['storeName','storeCode','storeAddress','recipientName','phone'];
export const fields = {
  meet:['meetingPlace','meetingTime'], seven:store, family:store,
  post:['recipientName','phone','postalCode','address']
};
export const labels = {
  meetingPlace:'面交地點', meetingTime:'面交時間', storeName:'門市名稱', storeCode:'門市代碼',
  storeAddress:'門市地址', recipientName:'收件人', phone:'手機號碼', postalCode:'郵遞區號', address:'地址'
};
export function request(quote, code, values) {
  const fee = quote.fees[code];
  if (!Object.hasOwn(fields, code) || !Number.isInteger(fee) || fee < 0) throw new Error('請確認運費');
  const shippingInfo = {};
  for (const key of fields[code]) {
    shippingInfo[key] = String(values[key] ?? '').trim();
    if (!shippingInfo[key]) throw new Error('請填寫' + labels[key]);
  }
  return {shippingCode:code, shippingInfo, confirmedShippingFee:fee, confirmedUnitPrice:quote.price};
}
