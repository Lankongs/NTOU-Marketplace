/**
 * 頁面與區塊載入狀態管理（aria-busy、骨架↔內容切換、淡入動畫）。
 */

export function triggerFadeIn(element) {
  if (!element?.classList) return;
  element.classList.remove("ntou-fade-in");
  try {
    // 觸發重排以重新播放動畫
    void element.offsetWidth;
  } catch {
    // 測試環境的簡易 mock 可能沒有 offsetWidth
  }
  element.classList.add("ntou-fade-in");
}

export function markBusy(container, busy) {
  if (!container) return;
  const isBusy = Boolean(busy);
  container.setAttribute?.("aria-busy", String(isBusy));
  if (!isBusy) {
    triggerFadeIn(container);
  }
}

export function setRegionLoading({ skeletonEl, contentEl, loading }) {
  const isLoading = Boolean(loading);
  if (isLoading) {
    if (skeletonEl) skeletonEl.hidden = false;
    if (contentEl) contentEl.hidden = true;
    return;
  }
  if (skeletonEl) skeletonEl.hidden = true;
  if (contentEl) {
    contentEl.hidden = false;
    triggerFadeIn(contentEl);
  }
}
