import * as api from "./messageApi.js";

const byId = id => document.getElementById(id);
const input = byId("content");
const historyBox = byId("history");
const peers = new Map();
const drafts = new Map();
let me, active, listCursor;
let listBusy = false;
let countVersion = 0;
let listChanged = false;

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
    location.replace("./login.html");
    return "請重新登入。";
  }
  if (error.status === 403) return "驗證失敗，請重新整理頁面。";
  return error.status ? error.message : "連線失敗，請稍後重試。";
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
  if (!row) {
    const button = element("button", "chat-peer", "");
    button.onclick = () => openChat(peer.id);
    row = { button, badge: element("span", "badge text-bg-danger rounded-pill", "") };
    peers.set(peer.id, row);
    button.dataset.peer = peer.id;
  }
  row.lastMessage = lastMessage;
  const list = byId("peers");
  const next = Array.from(list.children).find(button =>
    compare(lastMessage, peers.get(Number(button.dataset.peer)).lastMessage) > 0);
  list.insertBefore(row.button, next || null);
  row.button.replaceChildren(
    element("span", "chat-avatar", Array.from(peer.displayName)[0] || "人"),
    element("strong", "text-truncate", peer.displayName),
    element("time", "", time(lastMessage.sentAt)),
    element("span", "small text-secondary text-truncate", lastMessage.content),
    row.badge
  );
  row.badge.hidden = !unreadCount;
  row.badge.textContent = unreadCount;
}

// 未讀數量包含尚未翻到的歷史訊息，不能直接把目前對話歸零。
async function updateCounts() {
  const version = ++countVersion;
  try {
    const result = await api.unread();
    if (version !== countVersion) return;
    const counts = new Map(result.conversations.map(item => [item.peerId, item.unreadCount]));
    for (const [id, row] of peers) {
      row.badge.textContent = counts.get(id) || 0;
      row.badge.hidden = !counts.get(id);
    }
  } catch (error) {
    if (version === countVersion) status("list-status", "未讀數量更新失敗。" + failure(error));
  }
}

async function loadList(cursor) {
  if (listBusy) return;
  listBusy = true;
  listChanged = false;
  byId("refresh").disabled = byId("more").disabled = true;
  status("list-status", "載入中…");
  try {
    const page = await api.conversations(cursor);
    // 請求期間若剛送出訊息，舊清單可能還沒有這筆對話。
    if (listChanged) return;
    if (!cursor) {
      peers.clear();
      byId("peers").replaceChildren();
    }
    for (const item of page.items) showPeer(item);
    selectPeer();
    listCursor = page.nextCursor;
    byId("more").hidden = !page.hasMore;
    status("list-status", peers.size ? "" : "尚無聊天紀錄");
    await updateCounts();
  } catch (error) {
    status("list-status", failure(error) + " 請重新載入清單。");
  } finally {
    listBusy = false;
    byId("refresh").disabled = byId("more").disabled = false;
    if (listChanged) loadList(cursor);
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
  if (active !== chat || document.hidden || chat.reading || !chat.visible.size) return;
  const nodes = [...chat.visible].filter(visibleEnough).slice(0, 100);
  if (!nodes.length) return;
  chat.reading = true;
  try {
    await api.markRead(chat.id, nodes.map(node => node.dataset.id));
    for (const node of nodes) {
      stopWatching(chat, chat.messages.get(node.dataset.id));
      if (active !== chat && active?.id === chat.id) {
        const current = active.messages.get(node.dataset.id);
        if (current) stopWatching(active, current);
      }
    }
    updateCounts();
  } catch (error) {
    if (active !== chat) return;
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
    line.append(element("div", "chat-bubble", message.content), meta);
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
  if (chat.loading || chat !== active) return;
  chat.loading = true;
  byId("older").disabled = true;
  issue(chat, "");
  try {
    const page = await api.historyPage(chat.id, { before, signal: chat.controller.signal });
    // 切換後即使又選回同一會員，也只接受最新開啟的對話。
    if (active !== chat) return;
    chat.peer = page.peer;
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
    if (active !== chat) return;
    const text = failure(error);
    if (!before) status("thread-status", "");
    issue(chat, text, () => loadHistory(chat, before));
  } finally {
    chat.loading = false;
    if (active === chat) byId("older").disabled = false;
  }
}

function openChat(id) {
  // 只取消歷史查詢，已送出的 POST 和 PATCH 仍需等待後端結果。
  active?.controller.abort();
  active?.observer.disconnect();
  active = null;
  byId("chat").classList.toggle("open", id != null);
  byId("messages").replaceChildren();
  byId("older").hidden = byId("composer").hidden = byId("issue").hidden = true;
  byId("peer-name").textContent = "對話紀錄";
  const url = new URL(location.href);
  if (id == null) url.searchParams.delete("peerId");
  else url.searchParams.set("peerId", id);
  history.replaceState(null, "", url);
  if (id == null) {
    status("thread-status", "請從左側選擇聊天對象");
  } else if (!Number.isSafeInteger(id) || id <= 0 || id === me) {
    status("thread-status", id === me ? "不能與自己聊天。" : "聊天對象無效。");
  } else {
    if (!drafts.has(id)) drafts.set(id, { text: "", sending: false });
    active = { id, draft: drafts.get(id), messages: new Map(), visible: new Set(), controller: new AbortController() };
    input.value = active.draft.text;
    observeIncoming(active);
    status("thread-status", "訊息載入中…");
    loadHistory(active);
  }
  selectPeer();
}

function updateComposer() {
  const draft = active.draft;
  input.disabled = draft.sending;
  const blank = /^[\s\u001c-\u001f]*$/u.test(draft.text);
  byId("send").disabled = draft.sending || blank || draft.text.length > 2000;
  byId("send").textContent = draft.sending ? "傳送中…" : draft.uuid ? "重新傳送" : "傳送";
}

async function send(event) {
  event.preventDefault();
  if (!active?.peer || byId("send").disabled) return;
  const chat = active;
  const { draft, id, peer } = chat;
  draft.sending = true;
  updateComposer();
  issue(active, "");
  try {
    // 逾時不代表後端沒有收到，未修改的草稿重送時保留原 UUID。
    draft.uuid ??= crypto.randomUUID();
    const message = await api.sendMessage(id, { clientMessageId: draft.uuid, content: draft.text });
    draft.text = "";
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
    if (active !== chat) return;
    const text = crypto.randomUUID ? failure(error) : "請使用 HTTPS 或 localhost 開啟聊天室。";
    issue(active, error.name === "TimeoutError" ? "傳送逾時，結果尚未確認。可用原訊息重新傳送。" : "傳送失敗。" + text);
  } finally {
    draft.sending = false;
    if (active?.id === id) updateComposer();
  }
}

async function init() {
  byId("refresh").disabled = true;
  try {
    me = (await api.currentMember()).id;
  } catch (error) {
    status("list-status", failure(error));
    byId("refresh").disabled = false;
    byId("refresh").onclick = init;
    return;
  }
  byId("refresh").onclick = () => loadList();
  byId("more").onclick = () => loadList(listCursor);
  byId("older").onclick = () => loadHistory(active, active.before);
  byId("back").onclick = () => openChat(null);
  byId("composer").onsubmit = send;
  input.oninput = () => {
    active.draft.text = input.value;
    active.draft.uuid = null;
    updateComposer();
  };
  // 長訊息可能永遠達不到 50% 交集，捲動及返回分頁時重新確認位置。
  const checkVisible = () => { if (active) readVisible(active); };
  historyBox.addEventListener("scroll", checkVisible, { passive: true });
  window.addEventListener("scroll", checkVisible, { passive: true });
  window.addEventListener("resize", checkVisible);
  document.addEventListener("visibilitychange", checkVisible);
  loadList();
  const peer = new URLSearchParams(location.search).get("peerId");
  if (peer !== null) openChat(/^\d+$/.test(peer) ? Number(peer) : NaN);
}

init();
