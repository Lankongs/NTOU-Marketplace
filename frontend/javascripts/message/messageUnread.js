import { unread } from "./messageApi.js";
import { createPolling } from "./messagePolling.js";

let button, dot;
let memberId;
let managedByChat = false;
let generation = 0;
let total = 0;

function render() {
  if (!dot) return;
  dot.hidden = total === 0;
  button.setAttribute("aria-label", total ? "聊天室，有未讀訊息" : "聊天室");
}

const polling = createPolling(async signal => {
  const version = generation;
  const result = await unread(undefined, signal);
  // 切換帳號或離開頁面後，舊查詢不能重新點亮紅點。
  if (!signal.aborted && version === generation) updateMessageUnread(result.totalUnread);
}, error => {
  // 暫時斷線保留上一筆統計，退避由共用輪詢器處理。
  if (error.status === 401) setMessageUnreadMember(null);
}, 5000);

function resume() {
  if (button && memberId != null && !managedByChat && !document.hidden) polling.resume();
}

// 導覽列只綁定一次；聊天室直接提供既有查詢結果。
export function initMessageUnread(chatButton, chatPage) {
  if (!chatButton || button) return;
  button = chatButton;
  dot = button.querySelector("[data-message-unread]");
  managedByChat = chatPage;
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) polling.pause();
    else resume();
  });
  window.addEventListener("pagehide", () => polling.pause());
  // 從瀏覽器快取返回時，等會員模組重新確認 Session 再開始查詢。
  window.addEventListener("pageshow", event => {
    if (event.persisted) setMessageUnreadMember(null);
  });
  resume();
}

// 只有會員驗證成功才啟動，登出或 401 時清除帳號與紅點。
export function setMessageUnreadMember(id) {
  if (id === memberId) return;
  memberId = id;
  generation++;
  polling.pause();
  total = 0;
  render();
  resume();
}

// 查詢成功才更新，不把連線失敗或進入聊天室當成已讀。
export function updateMessageUnread(count) {
  if (!Number.isSafeInteger(count) || count < 0) return;
  total = count;
  render();
}
