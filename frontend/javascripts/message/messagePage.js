import { compressImageFile } from "../product/productImageUpload.js";
import * as api from "./messageApi.js";
import { createPolling } from "./messagePolling.js";
import { setMessageUnreadMember, updateMessageUnread } from "./messageUnread.js";

const byId = id => document.getElementById(id);
const input = byId("content");
const historyBox = byId("history");
const peers = new Map();
const drafts = new Map();
let me, active, listCursor;
let listBusy = false;
let countVersion = 0;
let contextRequest;
let listChanged = false;
let sessionExpired = false;
let previousCounts = new Map();
let listTicks = 0;
let locked = false;
let generation = 0;
let verifying = false;
let listRequest;
let listLoaded = false;
const polling = createPolling(sync, error => {
  status("list-status", failure(error) + (error.status === 401 ? "" : " 將自動重試。"));
});

function element(tag, className, text) {
  const node = document.createElement(tag);
  node.className = className;
  node.textContent = text;
  return node;
}

function status(id, text) {
  byId(id).textContent = text;
  byId(id).hidden = !text;
}

function time(value) {
  return new Date(value).toLocaleString("zh-TW", {
    month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit", hour12: false
  });
}

function failure(error) {
  if (error.name === "TimeoutError") return "請求逾時，請稍後重試。";
  if (error.status === 401) {
    lockSession();
    clearSession();
    setMessageUnreadMember(null);
    sessionExpired = true;
    polling.pause();
    location.replace("./login.html");
    return "請重新登入。";
  }
  if (error.status === 403) return "驗證失敗，請重新整理頁面。";
  return error.status ? error.message : "連線失敗，請稍後重試。";
}

function allowed(version = generation) {
  return !locked && !sessionExpired && version === generation;
}

// 離開前隱藏私人資料，避免瀏覽器快取在重新驗證前顯示舊畫面。
function lockSession() {
  locked = true;
  verifying = false;
  generation++;
  countVersion++;
  polling.pause();
  listRequest?.abort();
  contextRequest?.abort();
  active?.controller.abort();
  if (active) active.loading = false;
  listBusy = false;
  byId("chat").inert = true;
  byId("chat").style.visibility = "hidden";
  byId("chat-session-status").hidden = false;
  status("chat-session-text", "正在確認登入狀態…");
  byId("chat-session-retry").hidden = true;
  setMessageUnreadMember(null);
}

function clearSession() {
  active?.observer.disconnect();
  active = null;
  peers.clear();
  drafts.clear();
  previousCounts.clear();
  listCursor = null;
  byId("peers").replaceChildren();
  byId("messages").replaceChildren();
  input.value = "";
  byId("composer").hidden = true;
  byId("remove-image").textContent = "";
  byId("chat-image").value = "";
  byId("peer-name").textContent = "對話紀錄";
  updateMessageUnread(0);
}

async function restoreSession() {
  if (!locked || verifying || sessionExpired) return;
  verifying = true;
  const version = generation;
  byId("chat-session-retry").hidden = true;
  try {
    const user = await api.currentMember();
    if (version !== generation) return;
    if (user.id !== me) {
      clearSession();
      sessionExpired = true;
      // 不把原帳號的 peerId 或交易入口帶入新帳號。
      location.replace("./messages.html");
      return;
    }
    if (!active && (new URLSearchParams(location.search).has("productId")
        || new URLSearchParams(location.search).has("orderId"))) {
      // 尚未解析完成的入口仍需以同一帳號重新驗證。
      location.replace(location.href);
      return;
    }
    locked = false;
    setMessageUnreadMember(me);
    byId("chat").inert = false;
    byId("chat").style.visibility = "";
    byId("chat-session-status").hidden = true;
    byId("refresh").disabled = byId("more").disabled = byId("older").disabled = false;
    if (active) {
      active.controller = new AbortController();
      if (!active.peer) loadHistory(active);
      else updateComposer();
    }
    if (!listLoaded) loadList();
    if (active) readVisible(active);
    if (!document.hidden) polling.resume();
  } catch (error) {
    if (version !== generation) return;
    status("chat-session-text", failure(error));
    byId("chat-session-retry").hidden = sessionExpired;
  } finally {
    if (version === generation) verifying = false;
  }
}

function issue(chat, text, retry) {
  if (chat !== active) return;
  status("reason", text);
  byId("issue").hidden = !text;
  byId("retry").hidden = !retry;
  byId("retry").onclick = retry || null;
}

function selectPeer() {
  for (const [id, row] of peers) {
    row.button.setAttribute("aria-current", String(id === active?.id));
  }
}

// 與後端游標一致，同一毫秒再以訊息 ID 比較先後。
function compare(a, b) {
  return Date.parse(a.sentAt) - Date.parse(b.sentAt) || (a.id > b.id ? 1 : a.id < b.id ? -1 : 0);
}

function showPeer({ peer, lastMessage, unreadCount }) {
  let row = peers.get(peer.id);
  if (row && compare(lastMessage, row.lastMessage) < 0) return;
  if (row && compare(lastMessage, row.lastMessage) === 0 && row.name === peer.displayName) return;
  if (!row) {
    const button = element("button", "chat-peer", "");
    button.onclick = () => openChat(peer.id);
    row = { button, badge: element("span", "badge text-bg-danger rounded-pill", "") };
    peers.set(peer.id, row);
    button.dataset.peer = peer.id;
  }
  row.lastMessage = lastMessage;
  row.name = peer.displayName;
  const list = byId("peers");
  const next = Array.from(list.children).find(button =>
    compare(lastMessage, peers.get(Number(button.dataset.peer)).lastMessage) > 0);
  list.insertBefore(row.button, next || null);
  row.button.replaceChildren(
    element("span", "chat-avatar", Array.from(peer.displayName)[0] || "人"),
    element("strong", "text-truncate", peer.displayName),
    element("time", "", time(lastMessage.sentAt)),
    element("span", "small text-secondary text-truncate",
      (lastMessage.senderId === me ? "你：" : "") + (lastMessage.content || "［圖片］")),
    row.badge
  );
  row.badge.hidden = !unreadCount;
  row.badge.textContent = unreadCount;
}

function applyCounts(counts) {
  for (const [id, row] of peers) {
    row.badge.textContent = counts.get(id) || 0;
    row.badge.hidden = !counts.get(id);
  }
}

// 未讀數量包含尚未翻到的歷史訊息，不能直接把目前對話歸零。
async function updateCounts() {
  if (!allowed()) return;
  const version = ++countVersion;
  try {
    const result = await api.unread();
    if (version !== countVersion) return;
    if (!sessionExpired) updateMessageUnread(result.totalUnread);
    const counts = new Map(result.conversations.map(item => [item.peerId, item.unreadCount]));
    applyCounts(counts);
  } catch (error) {
    if (version === countVersion) status("list-status", "未讀數量更新失敗。" + failure(error));
  }
}

function mergeHistory(chat, items) {
  const log = byId("messages");
  const bottom = historyBox.scrollHeight - historyBox.scrollTop - historyBox.clientHeight <= 24;
  const top = historyBox.getBoundingClientRect().top;
  const anchor = bottom ? null : Array.from(log.children).find(node => node.getBoundingClientRect().bottom > top);
  const position = anchor?.getBoundingClientRect().top;
  appendMessages(chat, items);
  if (bottom) historyBox.scrollTop = historyBox.scrollHeight;
  else if (anchor) historyBox.scrollTop += anchor.getBoundingClientRect().top - position;
}

async function syncHistory(chat, signal) {
  if (!chat?.peer || chat.loading) return;
  const options = { signal };
  // 每輪最多補四頁。游標逐頁前進，下輪接續尚未載完的資料。
  for (let i = 0; i < 4; i++) {
    const after = chat.after;
    const page = await api.historyPage(chat.id, { ...options, after });
    signal.throwIfAborted();
    if (active !== chat) return;
    mergeHistory(chat, page.items);
    chat.after = page.hasMore && after ? page.nextCursor : page.latestCursor || after;
    if (!after || !page.hasMore || !chat.after) break;
  }

  // 增量游標看不到較晚落庫的舊排序鍵，也看不到既有訊息變成已讀。
  // 定期由最新頁往前核對，涵蓋目前已載入的範圍，每輪最多一頁。
  if (chat.recheck || ++chat.ticks >= 5) {
    const earliest = byId("messages").children[0];
    const boundary = earliest && chat.messages.get(earliest.dataset.id).message;
    const page = await api.historyPage(chat.id, { ...options, before: chat.recheck });
    signal.throwIfAborted();
    if (active !== chat) return;
    // 核對已載入區間，保留由使用者控制的歷史分頁。
    mergeHistory(chat, boundary && chat.recheck
      ? page.items.filter(item => compare(item, boundary) >= 0) : page.items);
    chat.recheck = boundary && page.hasMore && page.items.length && compare(page.items[0], boundary) > 0
      ? page.nextCursor : null;
    chat.ticks = 0;
  }
  if (chat.latest) showPeer({ peer: chat.peer, lastMessage: chat.latest,
    unreadCount: Number(peers.get(chat.id)?.badge.textContent || 0) });
}

async function sync(signal) {
  const chat = active;
  await syncHistory(chat, signal);
  signal.throwIfAborted();
  const version = ++countVersion;
  const result = await api.unread(undefined, signal);
  signal.throwIfAborted();
  // 已讀操作可能已發出更新的統計查詢，避免沿用較早的結果。
  if (version !== countVersion) return;
  // 將聊天室既有統計同步給導覽列，避免同頁再查一次 API。
  if (!sessionExpired) updateMessageUnread(result.totalUnread);
  const counts = new Map(result.conversations.map(item => [item.peerId, item.unreadCount]));
  const increased = [...counts].some(([id, count]) => count > (previousCounts.get(id) || 0));
  if (++listTicks >= 15 || increased) {
    if (!listBusy) {
      const page = await api.conversations(undefined, signal);
      signal.throwIfAborted();
      for (const item of page.items) showPeer(item);
      // 若新對象因舊排序鍵落在清單首頁之外，直接取得該對話最新一頁。
      const missing = [...counts.keys()].find(id => !peers.has(id));
      if (missing !== undefined) {
        const history = await api.historyPage(missing, { signal });
        signal.throwIfAborted();
        const lastMessage = history.items.at(-1);
        if (lastMessage) showPeer({ peer: history.peer, lastMessage, unreadCount: counts.get(missing) });
      }
      listTicks = 0;
      previousCounts = new Map([...counts].filter(([id]) => peers.has(id)));
    }
  } else {
    previousCounts = counts;
  }
  if (version === countVersion) applyCounts(counts);
  selectPeer();
  status("list-status", peers.size ? "" : "尚無聊天紀錄");
}

async function loadList(cursor) {
  if (listBusy || !allowed()) return;
  const version = generation;
  listRequest = new AbortController();
  listBusy = true;
  listChanged = false;
  byId("refresh").disabled = byId("more").disabled = true;
  status("list-status", "載入中…");
  try {
    const page = await api.conversations(cursor, listRequest.signal);
    if (!allowed(version)) return;
    // 請求期間若剛送出訊息，舊清單可能還沒有這筆對話。
    if (listChanged) return;
    if (!cursor) {
      peers.clear();
      byId("peers").replaceChildren();
    }
    for (const item of page.items) showPeer(item);
    selectPeer();
    listCursor = page.nextCursor;
    listLoaded = true;
    byId("more").hidden = !page.hasMore;
    status("list-status", peers.size ? "" : "尚無聊天紀錄");
    await updateCounts();
  } catch (error) {
    if (!allowed(version)) return;
    status("list-status", failure(error) + " 請重新載入清單。");
  } finally {
    if (allowed(version)) {
      listBusy = false;
      byId("refresh").disabled = byId("more").disabled = false;
      if (listChanged) loadList(cursor);
    }
  }
}

// 短訊息至少看見一半；超長訊息改以可見捲動區的一半為準。
function visibleEnough(node) {
  const box = historyBox.getBoundingClientRect();
  const rect = node.getBoundingClientRect();
  const top = Math.max(0, box.top);
  const bottom = Math.min(window.innerHeight, box.bottom);
  const height = Math.min(rect.bottom, bottom) - Math.max(rect.top, top);
  return height > 0 && height >= Math.min(rect.height, bottom - top) / 2;
}

function observeIncoming(chat) {
  chat.observer = new IntersectionObserver(entries => {
    if (active !== chat) return;
    for (const entry of entries) {
      if (entry.isIntersecting && !chat.messages.get(entry.target.dataset.id)?.read) chat.visible.add(entry.target);
      else chat.visible.delete(entry.target);
    }
    readVisible(chat);
  }, { root: historyBox, threshold: [0, 0.5] });
}

function stopWatching(chat, row) {
  row.read = true;
  chat.visible.delete(row.line);
  chat.observer.unobserve(row.line);
}

async function readVisible(chat) {
  if (!allowed() || active !== chat || document.hidden || chat.reading || !chat.visible.size) return;
  const version = generation;
  const nodes = [...chat.visible].filter(visibleEnough).slice(0, 100);
  if (!nodes.length) return;
  chat.reading = true;
  try {
    await api.markRead(chat.id, nodes.map(node => node.dataset.id), () => allowed(version));
    if (!allowed(version)) return;
    for (const node of nodes) {
      stopWatching(chat, chat.messages.get(node.dataset.id));
      if (active !== chat && active?.id === chat.id) {
        const current = active.messages.get(node.dataset.id);
        if (current) stopWatching(active, current);
      }
    }
    updateCounts();
  } catch (error) {
    if (!allowed(version) || active !== chat) return;
    issue(chat, "已讀更新失敗。" + failure(error), () => {
      issue(chat, "");
      readVisible(chat);
    });
    return;
  } finally {
    chat.reading = false;
  }
  readVisible(chat);
}

function appendMessages(chat, items) {
  const log = byId("messages");
  for (const message of items) {
    const own = message.senderId === me;
    const existing = chat.messages.get(message.id);
    if (existing) {
      // 已讀時間只會從空值變為有值，較舊的回應不能把它改回未讀。
      if (message.readAt && !existing.message.readAt) {
        existing.message = message;
        if (own) existing.meta.textContent = "已讀 · " + time(message.sentAt);
        else stopWatching(chat, existing);
      }
      continue;
    }
    const line = element("div", own ? "chat-line mine" : "chat-line", "");
    const state = own ? (message.readAt ? "已讀 · " : "未讀 · ") : "";
    const meta = element("time", "chat-meta", state + time(message.sentAt));
    const bubble = element("div", "chat-bubble", message.content);
    if (message.imageId) {
      const image = document.createElement("img");
      image.alt = "聊天圖片";
      image.className = "d-block rounded img-fluid";
      image.style.maxHeight = "240px";
      image.style.objectFit = "contain";
      // 預留高度，避免附件載入後把正在閱讀的訊息往下推。
      image.width = image.height = 220;
      image.src = "/api/messages/" + encodeURIComponent(message.id) + "/images/" + encodeURIComponent(message.imageId);
      bubble.append(image);
    }
    line.append(bubble, meta);
    line.dataset.id = message.id;
    chat.messages.set(message.id, { message, line, meta, read: Boolean(message.readAt) });
    if (!chat.latest || compare(message, chat.latest) > 0) chat.latest = message;
    let next = null;
    for (let i = log.children.length - 1; i >= 0; i--) {
      const other = log.children[i];
      if (compare(message, chat.messages.get(other.dataset.id).message) > 0) break;
      next = other;
    }
    log.insertBefore(line, next);
    if (!message.readAt && message.receiverId === me && message.senderId === chat.id) {
      chat.observer.observe(line);
    }
  }
  status("thread-status", chat.messages.size ? "" : "還沒有訊息，傳個訊息打聲招呼吧！");
}

async function loadHistory(chat, before) {
  if (!allowed() || chat.loading || chat !== active) return;
  const version = generation;
  chat.loading = true;
  byId("older").disabled = true;
  issue(chat, "");
  try {
    const page = await api.historyPage(chat.id, { before, signal: chat.controller.signal });
    // 切換後即使又選回同一會員，也只接受最新開啟的對話。
    if (!allowed(version) || active !== chat) return;
    chat.peer = page.peer;
    if (!before) chat.after = page.latestCursor;
    chat.before = page.nextCursor;
    byId("peer-name").textContent = page.peer.displayName;
    const height = historyBox.scrollHeight;
    byId("older").hidden = !page.hasMore;
    appendMessages(chat, page.items);
    if (chat.pending) {
      appendMessages(chat, [chat.pending]);
      chat.pending = null;
    }
    byId("composer").hidden = false;
    if (before) historyBox.scrollTop += historyBox.scrollHeight - height;
    else historyBox.scrollTop = historyBox.scrollHeight;
    updateComposer();
  } catch (error) {
    if (!allowed(version) || active !== chat) return;
    const text = failure(error);
    if (!before) status("thread-status", "");
    issue(chat, text, () => loadHistory(chat, before));
  } finally {
    if (allowed(version)) {
      chat.loading = false;
      if (active === chat) byId("older").disabled = false;
    }
  }
}

function openChat(id) {
  if (!allowed()) return;
  contextRequest?.abort();
  // 只取消歷史查詢，已送出的 POST 和 PATCH 仍需等待後端結果。
  active?.controller.abort();
  polling.pause();
  active?.observer.disconnect();
  active = null;
  byId("chat").classList.toggle("open", id != null);
  byId("messages").replaceChildren();
  byId("older").hidden = byId("composer").hidden = byId("issue").hidden = true;
  byId("remove-image").textContent = "";
  byId("chat-image").value = "";
  byId("peer-name").textContent = "對話紀錄";
  const url = new URL(location.href);
  url.searchParams.delete("productId");
  url.searchParams.delete("orderId");
  if (id == null) url.searchParams.delete("peerId");
  else url.searchParams.set("peerId", id);
  history.replaceState(null, "", url);
  if (id == null) {
    status("thread-status", "請從左側選擇聊天對象");
  } else if (!Number.isSafeInteger(id) || id <= 0 || id === me) {
    status("thread-status", id === me ? "不能與自己聊天。" : "聊天對象無效。");
  } else {
    if (!drafts.has(id)) drafts.set(id, { text: "", sending: false });
    active = { id, draft: drafts.get(id), messages: new Map(), visible: new Set(), ticks: 0, controller: new AbortController() };
    input.value = active.draft.text;
    observeIncoming(active);
    status("thread-status", "訊息載入中…");
    loadHistory(active);
  }
  selectPeer();
  if (!document.hidden && !sessionExpired) polling.resume(false);
}

function resizeInput() {
  if (byId("composer").hidden) return;
  // 先清除舊高度才能在清空或切換草稿後縮回單行，上限由 CSS 控制。
  input.style.height = "auto";
  input.style.height = input.scrollHeight + (input.offsetHeight - input.clientHeight) + "px";
}

function updateComposer() {
  const draft = active.draft;
  input.disabled = draft.sending;
  byId("chat-image").disabled = draft.sending;
  const remove = byId("remove-image");
  remove.hidden = !draft.image;
  remove.disabled = draft.sending;
  remove.textContent = draft.image ? "移除圖片：" + draft.image.name : "";
  const blank = /^[\s\u001c-\u001f]*$/u.test(draft.text);
  byId("send").disabled = draft.sending || (blank && !draft.image) || draft.text.length > 2000;
  byId("send").title = draft.sending ? "傳送中…" : draft.uuid ? "重新傳送" : "傳送訊息";
  resizeInput();
}

async function send(event) {
  event.preventDefault();
  if (!allowed() || !active?.peer || byId("send").disabled) return;
  const version = generation;
  const chat = active;
  const { draft, id, peer } = chat;
  draft.sending = true;
  updateComposer();
  issue(active, "");
  try {
    // 逾時後重送同一草稿時，一併沿用識別碼與壓縮結果。
    draft.uuid ??= crypto.randomUUID();
    if (draft.image && !draft.compressed) {
      try {
        draft.compressed = await compressImageFile(draft.image);
      } catch (error) {
        if (allowed(version) && active === chat) issue(chat, error.message);
        return;
      }
    }
    if (!allowed(version)) return;
    const body = { clientMessageId: draft.uuid, content: draft.text };
    if (draft.image) body.image = draft.compressed;
    const message = await api.sendMessage(id, body, () => allowed(version));
    if (!allowed(version)) return;
    draft.text = "";
    draft.image = draft.compressed = null;
    draft.uuid = null;
    // 深連結可能開啟清單尚未載入的會員，重送時也要比較已取得的歷史紀錄。
    const last = active?.id === id ? active.latest || chat.latest : chat.latest;
    const lastMessage = last && compare(last, message) > 0 ? last : message;
    if (listBusy) listChanged = true;
    showPeer({ peer, lastMessage, unreadCount: Number(peers.get(id)?.badge.textContent || 0) });
    selectPeer();
    status("list-status", "");
    if (active?.id === id) {
      input.value = "";
      if (active.peer) appendMessages(active, [message]);
      else active.pending = message;
      if (active === chat && lastMessage === message) historyBox.scrollTop = historyBox.scrollHeight;
    }
  } catch (error) {
    if (!allowed(version) || active !== chat) return;
    const text = crypto.randomUUID ? failure(error) : "請使用 HTTPS 或 localhost 開啟聊天室。";
    issue(active, error.name === "TimeoutError" ? "傳送逾時，結果尚未確認。可用原訊息重新傳送。" : "傳送失敗。" + text);
  } finally {
    draft.sending = false;
    if (allowed() && active?.draft === draft) updateComposer();
  }
}

async function init() {
  const initialVersion = generation;
  byId("refresh").disabled = true;
  try {
    const user = await api.currentMember();
    if (!allowed(initialVersion)) return;
    me = user.id;
    setMessageUnreadMember(me);
  } catch (error) {
    if (!allowed(initialVersion)) return;
    status("list-status", failure(error));
    byId("refresh").disabled = false;
    byId("refresh").onclick = init;
    return;
  }
  byId("refresh").onclick = () => loadList();
  byId("more").onclick = () => loadList(listCursor);
  byId("older").onclick = () => loadHistory(active, active.before);
  byId("back").onclick = () => openChat(null);
  // 檔案跟著各自的草稿，切換對話時不共用選取狀態。
  function selectImage(file) {
    if (!allowed() || !active?.peer || active.draft.sending) return;
    issue(active, "");
    // 選取不同的圖片會改變訊息內容，需重新產生重試識別碼。
    active.draft.image = file;
    active.draft.compressed = active.draft.uuid = null;
    updateComposer();
  }
  byId("chat-image").onchange = event => {
    const file = event.target.files[0];
    event.target.value = "";
    if (!allowed() || !active?.peer || active.draft.sending) return;
    if (file && file.size > 5 * 1024 * 1024) {
      selectImage(null);
      issue(active, "每張圖片不可超過 5 MB。");
      return;
    }
    if (file) selectImage(file);
  };
  byId("remove-image").onclick = () => selectImage(null);
  byId("composer").onsubmit = send;
  let composing = false;
  input.addEventListener("compositionstart", () => { composing = true; });
  input.addEventListener("compositionend", () => { composing = false; });
  input.addEventListener("blur", () => { composing = false; });
  input.addEventListener("keydown", event => {
    // 某些瀏覽器在選字確認時已結束組字，仍會送出 keyCode 229。
    if (event.key !== "Enter" || event.shiftKey || composing || event.isComposing || event.keyCode === 229) return;
    event.preventDefault();
    if (!event.repeat && !byId("send").disabled) byId("composer").requestSubmit();
  });
  input.oninput = () => {
    if (!allowed() || !active) return;
    active.draft.text = input.value;
    active.draft.uuid = null;
    updateComposer();
  };
  // 長訊息可能永遠達不到 50% 交集，捲動及返回分頁時重新確認位置。
  const checkVisible = () => { if (active) readVisible(active); };
  historyBox.addEventListener("scroll", checkVisible, { passive: true });
  window.addEventListener("scroll", checkVisible, { passive: true });
  window.addEventListener("resize", checkVisible);
  window.addEventListener("resize", resizeInput);
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) polling.pause();
    else if (allowed()) {
      checkVisible();
      polling.resume();
    }
  });
  const params = new URLSearchParams(location.search);
  const version = generation;
  const productId = params.get("productId");
  const orderId = params.get("orderId");
  if (productId !== null || orderId !== null) {
    // 驗證後回到既有會員對話，重新整理時也不依賴商品或訂單仍存在。
    byId("chat").classList.toggle("open", true);
    byId("composer").hidden = true;
    status("thread-status", "正在確認聊天對象…");
    try {
      if (productId !== null && orderId !== null) {
        status("thread-status", "請一次使用一個聊天入口。");
      } else {
        contextRequest = new AbortController();
        const { signal } = contextRequest;
        const { peerId } = await api.chatContext(productId !== null ? "product" : "order", productId ?? orderId, signal);
        if (!signal.aborted && allowed(version)) openChat(peerId);
      }
    } catch (error) {
      if (allowed(version) && !contextRequest?.signal.aborted) status("thread-status", failure(error));
    } finally {
      contextRequest = null;
    }
    if (!allowed(version)) return;
    loadList();
    if (!active && !document.hidden && !sessionExpired) polling.resume(false);
    return;
  }
  loadList();
  const peer = params.get("peerId");
  if (peer !== null) openChat(/^\d+$/.test(peer) ? Number(peer) : NaN);
  else if (!document.hidden && !sessionExpired) polling.resume(false);
}

// 初次會員查詢尚未完成時也可能進入 BFCache，因此先綁定生命週期。
window.addEventListener("pagehide", lockSession);
byId("chat-session-retry").onclick = restoreSession;
window.addEventListener("pageshow", event => {
  if (event.persisted) restoreSession();
});
init();
