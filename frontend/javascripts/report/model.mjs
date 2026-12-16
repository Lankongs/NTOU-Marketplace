export const labels = {
  BUYER_ABANDONED_AUCTION: '得標後棄標', BUYER_FAILED_TO_ORDER: '得標後未下單',
  BUYER_NON_PAYMENT: '未付款', BUYER_FAILED_TO_COLLECT: '無故未取貨',
  SELLER_IMPROPER_DELIST: '不當下架或取消競標', SELLER_REFUSED_TRANSACTION: '賣家拒絕履約',
  SELLER_NON_DELIVERY: '收款後未交付', OTHER: '其他交易違規',
  PENDING: '待審', REJECTED: '已駁回', CONFIRMED: '已成立',
  WARN: '警告', REJECT: '駁回', SUSPEND: '交易停權', RESTORE: '復權',
  ACTIVE: '正常', SUSPENDED: '已停權'
};

export function submission(key, id, type, description, evidenceText) {
  if (!['productId', 'orderId'].includes(key) || !id.trim() || !description.trim() || !evidenceText.trim())
    throw new Error('請填寫交易編號、說明與證據。');
  return { [key]: id.trim(), violationType: type, description: description.trim(), evidenceText: evidenceText.trim() };
}

export function decision(action, reason, version) {
  if (!reason.trim() || reason.length > 500) throw new Error('理由須為 1 至 500 字。');
  return action === 'RESTORE' ? { version, reason: reason.trim() } : { decision: action, reason: reason.trim() };
}
