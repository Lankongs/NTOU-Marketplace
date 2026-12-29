import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import * as api from "../javascripts/message/messageApi.js";

const json = (data, status = 200) => Response.json(data, { status });
const tick = () => new Promise(resolve => setImmediate(resolve));
const csrf = { headerName: "X-Test", token: "mock" };
test("圖片沿用聊天 CSRF 重試，讓瀏覽器設定 multipart 邊界", async t => {
  const photo = new File(["fixture"], "test.png", { type: "image/png" });
  const requests = [];
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path.endsWith("/csrf")) return json(csrf);
    assert.equal(options.credentials, "same-origin");
    assert.equal(options.headers[csrf.headerName], csrf.token);
    assert.equal(options.headers["Content-Type"], undefined);
    requests.push(options.body);
    return requests.length === 1 ? json({}, 403) : json({ imageId: "ok" }, 201);
  });
  for (const content of ["", "圖片說明"]) {
    const body = { clientMessageId: crypto.randomUUID(), content, image: photo };
    await api.sendMessage(2, body, () => true);
    const data = requests.at(-1);
    assert.equal(data.get("content"), content);
    assert.equal(data.get("clientMessageId"), body.clientMessageId);
    assert.deepEqual(data.getAll("image"), [photo]);
  }
  assert.equal(requests.length, 3);
  assert.equal(requests[0], requests[1]);
});

const peer = id => ({ id, displayName: "會員" + id });
const message = (id, senderId = 2, receiverId = 1) => ({
  id, senderId, receiverId, content: "<b>文字</b>", readAt: null, sentAt: "2026-12-01T10:00:00Z"
});

test("清單、歷史與未讀查詢沿用後端游標", async t => {
  const paths = [];
  t.mock.method(globalThis, "fetch", async (path, options) => {
    assert.equal(options.credentials, "same-origin");
    paths.push(path);
    return json({});
  });
  await api.conversations("aa-B");
  await api.historyPage(2, { before: "before_" });
  await api.historyPage(2, { after: "new" });
  await api.unread(2);
  assert.deepEqual(paths, ["/api/messages/conversations?cursor=aa-B",
    "/api/messages/with/2?before=before_", "/api/messages/with/2?after=new",
    "/api/messages/unread?peerId=2"]);
});

test("PATCH 遇 403 重新取 CSRF，204 不解析本文", async t => {
  let tokens = 0;
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return json({ ...csrf, token: String(++tokens) });
    assert.equal(path, "/api/messages/with/2/read");
    assert.equal(options.method, "PATCH");
    assert.equal(options.headers["X-Test"], String(tokens));
    assert.deepEqual(JSON.parse(options.body), { messageIds: ["a"] });
    return new Response(null, { status: tokens === 1 ? 403 : 204 });
  });
  assert.equal(await api.markRead(2, ["a"]), null);
  assert.equal(tokens, 2);
});

test("持續 403 只重試一次，保留非 JSON 錯誤狀態", async t => {
  const calls = t.mock.method(globalThis, "fetch", async path =>
    path.endsWith("/csrf") ? json(csrf) : new Response("", { status: 403 }));
  await assert.rejects(api.sendMessage(2, {}), { status: 403 });
  assert.equal(calls.mock.callCount(), 4);
});

test("舊傳送取得 CSRF 時已離開頁面，不再送出 POST", async t => {
  let active = true;
  const calls = t.mock.method(globalThis, "fetch", async path => {
    assert.equal(path, "/api/auth/csrf");
    active = false;
    return json(csrf);
  });
  await assert.rejects(api.sendMessage(2, { content: "舊草稿" }, () => active), { name: "AbortError" });
  assert.equal(calls.mock.callCount(), 1);
});

// 只模擬聊天室使用的 DOM 操作，不載入導覽列或連線實際後端。
class NodeStub {
  style = {};
  clientHeight = 36;
  offsetHeight = 38;
  children = [];
  dataset = {};
  classList = { toggle() {} };
  scrollHeight = 100;
  addEventListener(name, fn) { this[name] = fn; }
  getBoundingClientRect() { return this.rect || { top: 0, bottom: 100, height: 100 }; }
  insertBefore(node, next) {
    this.children = this.children.filter(n => n !== node);
    this.children.splice(next ? this.children.indexOf(next) : this.children.length, 0, node);
  }
  setAttribute(name, value) { this[name] = value; }
  append(...nodes) {
    this.children.push(...nodes.flatMap(n => n.fragment ? n.children : [n]));
  }
  prepend(node) {
    this.children = [...(node.fragment ? node.children : [node]), ...this.children.filter(n => n !== node)];
  }
  replaceChildren(...nodes) { this.children = nodes; }
}

test("聊天草稿可只選一張照片，移除後恢復空白檢查", async t => {
  const { nodes } = await page(t, path => {
    if (path === "/api/messages/with/2") return json({ peer: peer(2), items: [] });
  });
  const input = nodes["chat-image"];
  input.onchange({ target: { files: [new Blob([new Uint8Array(5 * 1024 * 1024 + 1)])] } });
  assert.equal(nodes.send.disabled, true);
  const file = new File(["mock"], "hello.png", { type: "image/png" });
  input.onchange({ target: { files: [file] } });
  assert.equal(nodes.send.disabled, false);
  assert.equal(nodes["remove-image"].hidden, false);
  nodes["remove-image"].onclick();
  assert.equal(nodes.send.disabled, true);
  assert.equal(nodes["remove-image"].hidden, true);
});

async function page(t, handler, search = "?peerId=2") {
  const html = readFileSync(new URL("../messages.html", import.meta.url), "utf8");
  const nodes = Object.fromEntries([...html.matchAll(/id="([^"]+)"/g)].map(m => [m[1], new NodeStub()]));
  const observers = [];
  const events = {};
  const redirects = [];
  globalThis.window = { innerHeight: 800, addEventListener(name, fn) { events[name] = fn; } };
  globalThis.document = {
    getElementById: id => nodes[id],
    createElement: () => new NodeStub(),
    createDocumentFragment: () => Object.assign(new NodeStub(), { fragment: true }),
    addEventListener: (name, fn) => { events[name] = fn; }
  };
  globalThis.location = { search, href: "http://localhost/messages.html" + search, replace: url => redirects.push(url) };
  globalThis.history = { replaceState() {} };
  globalThis.IntersectionObserver = class {
    observed = new Set();
    constructor(callback, options) { this.callback = callback; this.options = options; observers.push(this); }
    observe(node) { this.observed.add(node); }
    unobserve(node) { this.observed.delete(node); }
    disconnect() { this.observed.clear(); }
  };
  t.after(() => {
    events.pagehide?.();
    for (const key of ["window", "document", "location", "history", "IntersectionObserver"]) delete globalThis[key];
  });
  t.mock.method(globalThis, "fetch", async (path, options) => {
    const response = handler(path, options);
    if (response) return response;
    if (path === "/api/auth/me") return json({ user: { id: 1 } });
    if (path === "/api/auth/csrf") return json(csrf);
    if (path.endsWith("/conversations")) return json({ items: [] });
    if (path.endsWith("/unread")) return json({ conversations: [] });
    throw Error(path);
  });
  await import("../javascripts/message/messagePage.js?test=" + crypto.randomUUID());
  await tick();
  return { nodes, observers, events, redirects };
}

test("商品與訂單入口使用後端確認的對象，首次及既有對話共用歷史路徑", async t => {
  const paths = [];
  const { nodes } = await page(t, path => {
    paths.push(path);
    if (path === "/api/messages/context/order/order%201") return json({ peerId: 2 });
    if (path === "/api/messages/with/2") return json({ peer: peer(2), items: [] });
    if (path.endsWith("/conversations")) return json({ items: [
      { peer: peer(2), lastMessage: message("old"), unreadCount: 0 }
    ] });
  }, "?orderId=order%201&peerId=3");
  assert.equal(nodes["peer-name"].textContent, "會員2");
  assert.equal(nodes.composer.hidden, false);
  assert.equal(paths.includes("/api/messages/with/3"), false);
  nodes.peers.children[0].onclick();
  await tick();
  assert.equal(paths.filter(path => path === "/api/messages/with/2").length, 2);
});

test("BFCache 同帳號須先驗證，保留草稿、訊息與捲動，輪詢只恢復一次", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const check = Promise.withResolvers();
  let auth = 0, reads = 0;
  const { nodes, events } = await page(t, path => {
    if (path === "/api/auth/me") return ++auth === 1 ? json({ user: { id: 1 } }) : check.promise;
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [message("a")], latestCursor: "a" });
    if (path.endsWith("?after=a")) { reads++; return json({ items: [], latestCursor: "a" }); }
  });
  type(nodes, "草稿");
  nodes.history.scrollTop = 42;
  const original = nodes.messages.children[0];
  events.pagehide({ persisted: true });
  assert.equal(nodes.chat.style.visibility, "hidden");
  assert.equal(nodes.chat.inert, true);
  events.visibilitychange();
  events.pageshow({ persisted: true });
  events.pageshow({ persisted: true });
  t.mock.timers.tick(1000); await tick();
  assert.equal(auth, 2);
  assert.equal(reads, 0);
  check.resolve(json({ user: { id: 1 } })); await tick();
  assert.equal(nodes.chat.inert, false);
  assert.equal(nodes.content.value, "草稿");
  assert.equal(nodes.messages.children[0], original);
  assert.equal(nodes.history.scrollTop, 42);
  t.mock.timers.tick(0); await tick();
  assert.equal(reads, 1);
});

test("BFCache 改帳號清空舊資料及入口，延遲 POST 不污染新頁", async t => {
  let auth = 0;
  const pending = Promise.withResolvers();
  const { nodes, events, redirects } = await page(t, (path, options) => {
    if (path === "/api/auth/me") return json({ user: { id: ++auth === 1 ? 1 : 3 } });
    if (path.endsWith("/with/2") && options.method === "POST") return pending.promise;
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [message("old")] });
  });
  type(nodes, "舊草稿");
  const sending = submit(nodes);
  await tick();
  events.pagehide({ persisted: true });
  events.pageshow({ persisted: true });
  await tick();
  assert.deepEqual(redirects, ["./messages.html"]);
  assert.equal(nodes.content.value, "");
  assert.equal(nodes.messages.children.length, 0);
  assert.equal(nodes.peers.children.length, 0);
  pending.resolve(json(message("late", 1, 2), 201));
  await sending;
  assert.equal(nodes.messages.children.length, 0);
  assert.equal(nodes.chat.inert, true);
});

test("BFCache Session 失效清除舊資料並前往登入", async t => {
  let auth = 0;
  const { nodes, events, redirects } = await page(t, path => {
    if (path === "/api/auth/me") return ++auth === 1 ? json({ user: { id: 1 } }) : json({}, 401);
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [message("old")] });
  });
  type(nodes, "草稿");
  events.pagehide({ persisted: true });
  events.pageshow({ persisted: true });
  await tick();
  assert.equal(nodes.content.value, "");
  assert.equal(nodes.messages.children.length, 0);
  assert.deepEqual(redirects, ["./login.html"]);
});

test("BFCache 驗證網路失敗保持鎖定，可再次驗證後恢復", async t => {
  let auth = 0, posts = 0;
  const { nodes, events } = await page(t, (path, options) => {
    if (path === "/api/auth/me") {
      if (++auth === 2) return Promise.reject(new TypeError("offline"));
      return json({ user: { id: 1 } });
    }
    if (options.method === "POST") posts++;
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [] });
  });
  type(nodes, "草稿");
  events.pagehide({ persisted: true });
  events.pageshow({ persisted: true });
  await tick();
  assert.equal(nodes.chat.style.visibility, "hidden");
  assert.equal(nodes["chat-session-retry"].hidden, false);
  await submit(nodes);
  assert.equal(posts, 0);
  await nodes["chat-session-retry"].onclick();
  assert.equal(nodes.chat.style.visibility, "");
  assert.equal(nodes.content.value, "草稿");
});

test("商品入口可開啟既有紀錄，開啟時不自動傳送", async t => {
  const paths = [];
  const { nodes } = await page(t, (path, options) => {
    paths.push(options.method);
    if (path === "/api/messages/context/product/p") return json({ peerId: 2 });
    if (path === "/api/messages/with/2") return json({ peer: peer(2), items: [message("old")] });
  }, "?productId=p");
  assert.equal(nodes.messages.children.length, 1);
  assert.equal(paths.includes("POST"), false);
});

test("非法訂單入口顯示錯誤，不以指定的會員 ID 繞過驗證", async t => {
  const paths = [];
  const { nodes } = await page(t, path => {
    paths.push(path);
    if (path === "/api/messages/context/order/private") return json({ message: "找不到訂單。" }, 404);
  }, "?orderId=private&peerId=2");
  assert.equal(nodes["thread-status"].textContent, "找不到訂單。");
  assert.equal(nodes.composer.hidden, true);
  assert.equal(paths.some(path => path.includes("/with/")), false);
});

test("首則訊息驗證、防連點、失敗保留草稿及 UUID，下一筆使用新 UUID", async t => {
  const requests = [];
  const { nodes } = await page(t, (path, options) => {
    if (path !== "/api/messages/with/2") return;
    if (options.method !== "POST") return json({ peer: peer(2), items: [] });
    requests.push(JSON.parse(options.body));
    if (requests.length === 1) return json({ message: "暫時失敗" }, 503);
    return json(message(String(requests.length), 1, 2), requests.length === 2 ? 200 : 201);
  });
  const type = text => { nodes.content.value = text; nodes.content.oninput(); };
  const submit = () => nodes.composer.onsubmit({ preventDefault() {} });
  for (const text of ["  \n", "a".repeat(2001)]) {
    type(text);
    assert.equal(nodes.send.disabled, true);
  }
  type("test");
  await Promise.all([submit(), submit()]);
  assert.equal(requests.length, 1);
  assert.equal(nodes.content.value, "test");
  await submit();
  assert.equal(nodes.content.value, "");
  assert.match(requests[0].clientMessageId, /^[0-9a-f-]{36}$/);
  assert.deepEqual(requests[0], requests[1]);
  assert.equal(nodes.messages.children[0].children[0].textContent, "<b>文字</b>");
  type("test");
  await submit();
  assert.notEqual(requests[2].clientMessageId, requests[0].clientMessageId);
  assert.equal(nodes.peers.children.length, 1);
});

test("輪詢依游標補多頁，核對既有已讀與較晚落庫的訊息，保留草稿及捲動位置", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const own = message("a", 1, 2);
  let initial = true;
  let afterC = 0;
  const { nodes } = await page(t, path => {
    if (path.endsWith("/with/2")) {
      if (initial) {
        initial = false;
        return json({ peer: peer(2), items: [own], latestCursor: "a" });
      }
      return json({ items: [{ ...own, readAt: own.sentAt }, { ...message("0"), sentAt: "2026-12-01T09:00:00Z" }] });
    }
    if (path.endsWith("?after=a")) return json({ items: [message("b")], hasMore: true, nextCursor: "b" });
    if (path.endsWith("?after=b")) return json({ items: [message("b"), message("c")], latestCursor: "c" });
    if (path.endsWith("?after=c")) { afterC++; return json({ items: [], latestCursor: "c" }); }
    if (path.endsWith("/unread") && !initial) return json({ conversations: [{ peerId: 3, unreadCount: 2 }] });
    if (path.endsWith("/with/3")) return json({ peer: peer(3), items: [message("d", 3)] });
  });
  const original = nodes.messages.children[0];
  nodes.history.clientHeight = 20;
  nodes.history.scrollTop = 13;
  type(nodes, "草稿");
  for (let i = 0; i < 5; i++) { t.mock.timers.tick(1000); await tick(); }
  assert.equal(afterC, 4);
  assert.deepEqual(nodes.messages.children.map(node => node.dataset.id), ["0", "a", "b", "c"]);
  assert.equal(nodes.messages.children[1], original);
  assert.match(original.children[1].textContent, /^已讀/);
  assert.equal(nodes.history.scrollTop, 13);
  assert.equal(nodes.content.value, "草稿");
  assert.equal(nodes.peers.children.find(node => node.dataset.peer === 2).children[3].textContent, "<b>文字</b>");
  const newPeer = nodes.peers.children.find(node => node.dataset.peer === 3);
  assert.equal(newPeer.children[4].textContent, 2);
});

test("慢速輪詢不重疊，切換及背景取消 GET，恢復時立即執行", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const requests = [];
  const { nodes, events } = await page(t, (path, options) => {
    if (path.endsWith("/conversations")) return json({ items: [{ peer: peer(3), lastMessage: message("x", 3), unreadCount: 0 }] });
    if (path.includes("?after=")) {
      requests.push({ path, signal: options.signal });
      return new Promise((resolve, reject) => options.signal.addEventListener("abort", () => reject(options.signal.reason)));
    }
    if (path.includes("/with/")) {
      const id = Number(path.at(-1));
      return json({ peer: peer(id), items: [], latestCursor: "p" + id });
    }
  });
  t.mock.timers.tick(1000); await tick();
  t.mock.timers.tick(5000); await tick();
  assert.equal(requests.length, 1);
  nodes.peers.children[0].onclick(); await tick();
  assert.equal(requests[0].signal.aborted, true);
  document.hidden = true;
  events.visibilitychange();
  t.mock.timers.tick(8000); await tick();
  assert.equal(requests.length, 1);
  document.hidden = false;
  events.visibilitychange();
  t.mock.timers.tick(0); await tick();
  assert.match(requests[1].path, /with\/3/);
});

test("網路錯誤退避 5、10、30 秒，成功恢復 1 秒，401 停止", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  let calls = 0;
  const { redirects } = await page(t, path => {
    if (!path.includes("?after=")) {
      if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [], latestCursor: "a" });
      return;
    }
    calls++;
    if (calls <= 3) return Promise.reject(new TypeError("offline"));
    if (calls === 4) return json({ items: [], latestCursor: "a" });
    return new Response(null, { status: 401 });
  });
  const advance = async (delay, count) => {
    t.mock.timers.tick(delay);
    await tick();
    assert.equal(calls, count);
  };
  await advance(1000, 1);
  await advance(4999, 1);
  await advance(1, 2);
  await advance(10000, 3);
  await advance(30000, 4);
  await advance(1000, 5);
  await advance(60000, 5);
  assert.deepEqual(redirects, ["./login.html"]);
});

test("歷史前插去重，只有可見未讀收件才送 PATCH，成功後同步未讀數", async t => {
  const reads = [];
  const { nodes, observers, events } = await page(t, (path, options) => {
    if (path.endsWith("/conversations")) return json({ items: [{ peer: peer(2), lastMessage: message("a"), unreadCount: 2 }] });
    if (path.endsWith("/unread")) return json({ conversations: [{ peerId: 2, unreadCount: 2 - reads.length }] });
    if (path.endsWith("/read")) {
      reads.push(JSON.parse(options.body));
      return new Response(null, { status: 204 });
    }
    if (path.endsWith("?before=old")) return json({ peer: peer(2), items: [
      { ...message("old"), sentAt: "2026-11-30T00:00:00Z" }, message("a")] });
    if (path.endsWith("/with/2")) return json({ peer: peer(2), nextCursor: "old", hasMore: true,
      items: [message("a"), message("b", 1, 2), { ...message("c"), readAt: "2026-12-01" }] });
  });
  assert.equal(observers[0].observed.size, 1);
  await nodes.older.onclick();
  assert.equal(nodes.messages.children.length, 4);
  const [old, current] = nodes.messages.children;
  assert.equal(old.dataset.id, "old");
  document.hidden = true;
  observers[0].callback([{ target: old, isIntersecting: false }, { target: current, isIntersecting: true }]);
  assert.equal(reads.length, 0);
  document.hidden = false;
  events.visibilitychange();
  await tick();
  assert.deepEqual(reads, [{ messageIds: ["a"] }]);
  assert.equal(nodes.peers.children[0].children[4].textContent, 1);
});

test("切換對象後舊回應不能覆蓋新對話", async t => {
  const slow = Promise.withResolvers();
  const { nodes } = await page(t, path => {
    if (path.endsWith("/conversations")) return json({ items: [{ peer: peer(3), lastMessage: message("x", 3), unreadCount: 0 }] });
    if (path.endsWith("/with/2")) return slow.promise;
    if (path.endsWith("/with/3")) return json({ peer: peer(3), items: [] });
  });
  nodes.peers.children[0].onclick();
  await tick();
  slow.resolve(json({ peer: peer(2), items: [message("a")] }));
  await tick();
  assert.equal(nodes["peer-name"].textContent, "會員3");
  assert.equal(nodes.messages.children.length, 0);
});

test("未登入導向登入頁", async t => {
  const { redirects } = await page(t, () => new Response(null, { status: 401 }));
  assert.deepEqual(redirects, ["./login.html"]);
});

test("清單翻頁保留舊對話，歷史載入失敗可重試", async t => {
  let attempts = 0;
  const row = id => ({ peer: peer(id), lastMessage: message("m" + id, id), unreadCount: 0 });
  const { nodes } = await page(t, path => {
    if (path.endsWith("/conversations")) return json({ items: [row(2)], nextCursor: "next", hasMore: true });
    if (path.endsWith("?cursor=next")) return json({ items: [{ ...row(3),
      lastMessage: { ...message("m3", 3), sentAt: "2026-11-30T00:00:00Z" } }], hasMore: false });
    if (path.endsWith("/with/3")) {
      if (!attempts++) return json({ message: "暫時無法讀取" }, 503);
      return json({ peer: peer(3), items: [message("m3", 3)] });
    }
  }, "");
  await nodes.more.onclick();
  assert.equal(nodes.peers.children.length, 2);
  assert.equal(nodes.more.hidden, true);
  nodes.peers.children[1].onclick();
  await tick();
  assert.equal(nodes.reason.textContent, "暫時無法讀取");
  await nodes.retry.onclick();
  assert.equal(nodes.issue.hidden, true);
  assert.equal(nodes.messages.children.length, 1);
});

test("不向自己或無效對象發出歷史請求", async t => {
  const paths = [];
  const { nodes } = await page(t, path => { paths.push(path); }, "?peerId=1");
  assert.equal(nodes.composer.hidden, true);
  assert.equal(paths.some(path => path.includes("/with/")), false);
});

const submit = nodes => nodes.composer.onsubmit({ preventDefault() {} });
function type(nodes, value) {
  nodes.content.value = value;
  nodes.content.oninput();
}

test("初始摘要區分傳送者，鍵盤沿用表單並保護換行、選字及連按", async t => {
  const pending = Promise.withResolvers();
  let sends = 0;
  const own = { ...message("a", 1, 2), content: "自己" };
  const other = { ...message("b", 3), content: "對方" };
  const { nodes } = await page(t, (path, options) => {
    if (path.endsWith("/conversations")) return json({ items: [
      { peer: peer(2), lastMessage: own, unreadCount: 0 },
      { peer: peer(3), lastMessage: other, unreadCount: 0 }
    ] });
    if (options.method === "POST") { sends++; return pending.promise; }
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [own] });
  });
  const summary = id => nodes.peers.children.find(node => node.dataset.peer === id).children[3].textContent;
  assert.equal(summary(2), "你：自己");
  assert.equal(summary(3), "對方");
  let submitting;
  nodes.composer.requestSubmit = () => { submitting = submit(nodes); };
  const enter = (options = {}) => {
    let prevented = false;
    nodes.content.keydown({ key: "Enter", preventDefault() { prevented = true; }, ...options });
    return prevented;
  };
  type(nodes, "  ");
  enter();
  assert.equal(submitting, undefined);
  type(nodes, "中文");
  assert.equal(enter({ shiftKey: true }), false);
  nodes.content.compositionstart();
  assert.equal(enter(), false);
  nodes.content.compositionend();
  assert.equal(enter({ isComposing: true }), false);
  assert.equal(enter({ keyCode: 229 }), false);
  assert.equal(enter({ repeat: true }), true);
  assert.equal(submitting, undefined);
  enter();
  enter();
  await tick();
  assert.equal(sends, 1);
  pending.resolve(json({ ...message("z", 1, 2), content: "中文" }, 201));
  await submitting;
  assert.equal(summary(2), "你：中文");
});

test("POST 逾時解除鎖定，重送仍沿用原 UUID", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const bodies = [];
  const { nodes } = await page(t, (path, options) => {
    if (options.method === "POST") {
      bodies.push(options.body);
      if (bodies.length > 1) return json(message("x", 1, 2));
      return new Promise((resolve, reject) => {
        options.signal.addEventListener("abort", () => reject(options.signal.reason));
      });
    }
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [] });
  });
  type(nodes, "test");
  const first = submit(nodes);
  await tick();
  t.mock.timers.tick(10000);
  await first;
  assert.match(nodes.reason.textContent, /結果尚未確認/);
  assert.equal(nodes.send.disabled, false);
  assert.equal(nodes.content.value, "test");
  await submit(nodes);
  assert.equal(bodies.length, 2);
  assert.equal(bodies[0], bodies[1]);
});

test("超長訊息只露出邊緣時不已讀，進入半個捲動區才標記", async t => {
  let reads = 0;
  const { nodes, observers } = await page(t, path => {
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [message("long")] });
    if (path.endsWith("/read")) {
      reads++;
      return new Response(null, { status: 204 });
    }
  });
  const [line] = nodes.messages.children;
  assert.equal(observers[0].options.root, nodes.history);
  line.rect = { top: 98, bottom: 1098, height: 1000 };
  observers[0].callback([{ target: line, isIntersecting: true }]);
  await tick();
  assert.equal(reads, 0);
  line.rect = { top: 50, bottom: 1050, height: 1000 };
  nodes.history.scroll();
  await tick();
  assert.equal(reads, 1);
});

test("重複取得同一 ID 原地更新已讀，舊資料不能恢復未讀", async t => {
  const own = message("own", 1, 2);
  const { nodes } = await page(t, path => {
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [own], nextCursor: "a", hasMore: true });
    if (path.endsWith("?before=a")) return json({ peer: peer(2), items: [{ ...own, readAt: own.sentAt }],
      nextCursor: "b", hasMore: true });
    if (path.endsWith("?before=b")) return json({ peer: peer(2), items: [own] });
  });
  const [line] = nodes.messages.children;
  assert.match(line.children[1].textContent, /^未讀/);
  await nodes.older.onclick();
  await nodes.older.onclick();
  assert.equal(nodes.messages.children.length, 1);
  assert.equal(nodes.messages.children[0], line);
  assert.match(line.children[1].textContent, /^已讀/);
});

test("同毫秒的舊重送不覆蓋摘要或置頂，對話依 ID 排序", async t => {
  const latest = { ...message("b"), content: "最新" };
  const { nodes } = await page(t, (path, options) => {
    if (path.endsWith("/conversations")) return json({ items: [
      { peer: peer(3), lastMessage: message("c", 3), unreadCount: 0 },
      { peer: peer(2), lastMessage: latest, unreadCount: 0 }
    ] });
    if (options.method === "POST") return json(message("a", 1, 2), 200);
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [latest] });
  });
  type(nodes, "重送");
  await submit(nodes);
  assert.equal(nodes.peers.children[1].children[3].textContent, "最新");
  assert.deepEqual(nodes.messages.children.map(n => n.dataset.id), ["a", "b"]);
});

test("切換對象取消歷史 GET，保留 POST 和 PATCH，原對話完成後不干擾新草稿", async t => {
  const pending = Promise.withResolvers();
  const read = Promise.withResolvers();
  const older = Promise.withResolvers();
  const signals = {};
  const { nodes, observers } = await page(t, (path, options) => {
    if (path.endsWith("/conversations")) return json({ items: [
      { peer: peer(3), lastMessage: message("c", 3), unreadCount: 0 }
    ] });
    if (path.endsWith("?before=a")) { signals.get = options.signal; return older.promise; }
    if (options.method === "POST") { signals.post = options.signal; return pending.promise; }
    if (options.method === "PATCH") { signals.patch = options.signal; return read.promise; }
    if (path.endsWith("/with/2")) return json({ peer: peer(2), items: [message("x")], nextCursor: "a", hasMore: true });
    if (path.endsWith("/with/3")) return json({ peer: peer(3), items: [] });
  });
  nodes.older.onclick();
  observers[0].callback([{ target: nodes.messages.children[0], isIntersecting: true }]);
  type(nodes, "給會員2");
  const sending = submit(nodes);
  await tick();
  nodes.peers.children[0].onclick();
  await tick();
  assert.equal(signals.get.aborted, true);
  assert.equal(signals.post.aborted, false);
  assert.equal(signals.patch.aborted, false);
  type(nodes, "給會員3");
  pending.resolve(json(message("z", 1, 2), 201));
  read.resolve(new Response(null, { status: 204 }));
  older.resolve(json({ peer: peer(2), items: [message("old")] }));
  await sending;
  await tick();
  assert.equal(nodes.content.value, "給會員3");
  assert.equal(nodes.messages.children.length, 0);
  assert.equal(nodes["peer-name"].textContent, "會員3");
  assert.equal(nodes.peers.children.length, 2);
});
