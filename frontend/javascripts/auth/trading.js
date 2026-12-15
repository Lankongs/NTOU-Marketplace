import { api } from './api.js';

// 每次重新渲染交易操作時查詢，最終權限仍由後端寫入時判定。
export async function restrictNew(button) {
  if (!button) return;
  try {
    const { user } = await api('/api/auth/me');
    if (user.tradingStatus === 'SUSPENDED' || user.role === 'ADMIN') {
      button.disabled = true;
      button.textContent = user.role === 'ADMIN' ? '管理員不可交易' : '交易停權中';
    }
  } catch { /* 訪客仍可瀏覽，登入檢查由原流程處理。 */ }
}
