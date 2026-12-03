/**
 * 商品列表頁與管理頁共用的小型 UI 元件。
 */

/**
 * 在指定容器內顯示載入中、空狀態或錯誤訊息；
 * 若傳入 onRetry 函式，會附上「重新載入」按鈕。
 */
export function renderStatusMessage(
  container,
  message,
  { isError = false, onRetry = null, retryText = "重新載入" } = {},
) {
  if (!container) return;

  container.replaceChildren();
  const wrapper = document.createElement("div");
  wrapper.className = "col-12 mt-3";

  const text = document.createElement("p");
  text.className = isError ? "text-danger mb-2" : "text-muted mb-2";
  text.textContent = message;
  wrapper.appendChild(text);

  if (typeof onRetry === "function") {
    const retryBtn = document.createElement("button");
    retryBtn.type = "button";
    retryBtn.className = "btn btn-outline-primary btn-sm";
    retryBtn.textContent = retryText;
    retryBtn.addEventListener("click", onRetry);
    wrapper.appendChild(retryBtn);
  }

  container.appendChild(wrapper);
}

/**
 * 綁定商品卡片圖片載入失敗事件：破圖時自動替換為「無商品照片」佔位區塊。
 */
export function attachImageFallback(imgEl, { height = "180px", text = "無商品照片" } = {}) {
  if (!imgEl) return;
  imgEl.addEventListener("error", () => {
    const placeholder = document.createElement("div");
    placeholder.className =
      "card-img-top bg-light d-flex align-items-center justify-content-center text-muted";
    placeholder.style.height = height;
    placeholder.textContent = text;
    imgEl.replaceWith(placeholder);
  });
}
