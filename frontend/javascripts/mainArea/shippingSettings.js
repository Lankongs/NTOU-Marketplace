// 前端測試：沒有會員運費後端 API 前，運費暫存於目前瀏覽器分頁的 sessionStorage。
// 注意：cart.js 亦共用相同的 storage key。
const SHIPPING_FEE_STORAGE_KEY = "ntou_marketplace_seller_shipping_fees_preview_v1";

/**
 * 初始化個人頁面的賣家運費設定表單（讀取既設定值與儲存驗證）。
 */
export function initShippingSettings() {
  const form = document.getElementById("shipping-settings-form");
  const notice = document.getElementById("shipping-settings-notice");
  if (!form || !notice) return;

  try {
    const saved = JSON.parse(sessionStorage.getItem(SHIPPING_FEE_STORAGE_KEY) || "null");
    if (saved && typeof saved === "object") {
      for (const name of ["seven", "family", "post"]) {
        const fee = saved[name];
        const input = document.getElementById(`shipping-fee-${name}`);
        if (input && Number.isInteger(fee) && fee >= 0) {
          input.value = String(fee);
        }
      }
    }
  } catch (error) {
    console.warn("無法讀取測試運費設定", error);
  }

  form.addEventListener("submit", (event) => {
    event.preventDefault();
    if (!form.reportValidity()) return;

    const fees = {};
    for (const name of ["seven", "family", "post"]) {
      const input = document.getElementById(`shipping-fee-${name}`);
      const amount = Number(input.value);
      if (!input.value.trim() || !Number.isSafeInteger(amount) || amount < 0) {
        notice.className = "alert alert-danger";
        notice.textContent = "運費必須是 0 以上的整數。";
        notice.hidden = false;
        input.focus();
        return;
      }
      fees[name] = amount;
    }

    try {
      sessionStorage.setItem(SHIPPING_FEE_STORAGE_KEY, JSON.stringify({ meet: 0, ...fees }));
      notice.className = "alert alert-success";
      notice.textContent =
        "已儲存前端測試運費。請回購物車重新勾選商品並進入結帳，才會帶入最新金額。";
    } catch {
      notice.className = "alert alert-danger";
      notice.textContent = "儲存失敗，請檢查瀏覽器是否允許 sessionStorage。";
    }
    notice.hidden = false;
  });
}
