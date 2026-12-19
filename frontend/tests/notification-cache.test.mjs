import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { markAllNotificationsRead } from "../javascripts/notification/notificationApi.js";

const tick = () => new Promise(resolve => setImmediate(resolve));
const notice = title => ({ id: title, type: "SYSTEM", title, content: title, readAt: null });

class NodeStub {
  children = [];
  dataset = {};
  style = {};
  classList = { add() {}, remove() {}, toggle() {} };
  isConnected = true;
  constructor(tag = "") { this.tag = tag; }
  append(...nodes) {
    for (const node of nodes) node.parent = this;
    this.children.push(...nodes);
  }
  replaceChildren(...nodes) { this.children = []; this.append(...nodes); }
  remove() {
    if (this.parent) this.parent.children = this.parent.children.filter(node => node !== this);
  }
  setAttribute() {}
  removeAttribute() {}
  addEventListener(name, callback) { this[name] = callback; }
  querySelectorAll(selector) {
    return this.children.flatMap(node => [
      ...(selector === node.tag || (selector === "[data-notification-read]" && node.dataset.notificationRead) ? [node] : []),
      ...node.querySelectorAll(selector)
    ]);
  }
  querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
  getBoundingClientRect() { return { right: 300, bottom: 50 }; }
}

function setup(t, ids) {
  const nodes = Object.fromEntries(ids.map(id => [id, new NodeStub()]));
  const events = {};
  const streams = [];
  const paths = [];
  globalThis.document = {
    readyState: "complete", body: new NodeStub(), head: new NodeStub(),
    getElementById: id => nodes[id] || null,
    createElement: tag => new NodeStub(tag),
    querySelectorAll: () => [],
    addEventListener() {}
  };
  globalThis.window = {
    location: { href: "https://example.org/notifications.html", assign: path => paths.push(path) },
    innerWidth: 1000, innerHeight: 700,
    addEventListener(name, callback) { (events[name] ??= []).push(callback); },
    dispatchEvent(event) { events[event.type]?.forEach(fn => fn(event)); }
  };
  globalThis.EventSource = class {
    constructor() { streams.push(this); }
    addEventListener(name, callback) { this[name] = callback; }
    close() { this.closed = true; }
  };
  const fire = name => events[name]?.forEach(fn => fn({ persisted: true }));
  t.after(() => {
    fire("pagehide");
    for (const key of ["document", "window", "EventSource"]) delete globalThis[key];
  });
  return { nodes, streams, fire, paths };
}

test("通知鈴鐺 BFCache 隱藏舊通知、停止 SSE，只接受返回後的 Session 查詢", async t => {
  const { nodes, streams, fire } = setup(t, ["notify-button"]);
  const old = Promise.withResolvers();
  const current = Promise.withResolvers();
  let calls = 0;
  t.mock.method(globalThis, "fetch", async () => ++calls === 1 ? old.promise : current.promise);
  const { initNotificationMenu } = await import("../javascripts/notification/notificationMenu.js?cache-test");
  initNotificationMenu();
  await tick();
  fire("pagehide");
  const badge = nodes["notify-button"].children[0];
  const panel = document.body.children[0];
  assert.equal(panel.hidden, true);
  assert.equal(badge.hidden, true);
  fire("pageshow");
  await tick();
  assert.equal(calls, 2);
  old.resolve(Response.json([notice("舊帳號")]));
  await tick();
  assert.equal(badge.hidden, true);
  assert.equal(streams.length, 0);
  current.resolve(Response.json([notice("新帳號")]));
  await tick();
  assert.equal(badge.hidden, false);
  assert.equal(streams.length, 1);
  fire("pagehide");
  assert.equal(streams[0].closed, true);
  assert.equal(badge.hidden, true);
});

test("通知中心 BFCache 清除舊列表，返回的 401 不會恢復私人通知", async t => {
  const { nodes, fire } = setup(t, [
    "notification-page-list", "notification-read-all", "notification-summary",
    "notification-page-status", "notification-status-text", "notification-retry",
    "notification-login", "notification-notice"
  ]);
  let calls = 0;
  t.mock.method(globalThis, "fetch", async () => ++calls === 1
    ? Response.json([notice("舊帳號")]) : new Response(null, { status: 401 }));
  await import("../javascripts/notification/notificationPage.js?cache-test");
  await tick();
  assert.equal(nodes["notification-page-list"].children.length, 1);
  fire("pagehide");
  assert.equal(nodes["notification-page-list"].children.length, 0);
  assert.equal(nodes["notification-read-all"].disabled, true);
  fire("pageshow");
  await tick();
  assert.equal(nodes["notification-page-list"].children.length, 0);
  assert.equal(nodes["notification-login"].hidden, false);
});

test("通知中心舊帳號的全部已讀回應不影響新 Session 的未讀通知", async t => {
  const { nodes, fire } = setup(t, [
    "notification-page-list", "notification-read-all", "notification-summary",
    "notification-page-status", "notification-status-text", "notification-retry",
    "notification-login", "notification-notice"
  ]);
  const pending = Promise.withResolvers();
  let reads = 0;
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") return pending.promise;
    return Response.json([notice(++reads === 1 ? "舊帳號" : "新帳號")]);
  });
  await import("../javascripts/notification/notificationPage.js?cache-read-test");
  await tick();
  nodes["notification-read-all"].click();
  await tick();
  fire("pagehide");
  fire("pageshow");
  await tick();
  assert.equal(nodes["notification-read-all"].disabled, false);
  pending.resolve(new Response(null, { status: 204 }));
  await tick();
  assert.match(nodes["notification-summary"].textContent, /1 筆未讀/);
  assert.equal(nodes["notification-read-all"].disabled, false);
});

test("通知全部已讀取得 CSRF 後若 Session 待確認，不送出 PATCH", async t => {
  let active = true;
  let calls = 0;
  t.mock.method(globalThis, "fetch", async () => {
    calls++;
    active = false;
    return Response.json({ headerName: "X-Test", token: "mock" });
  });
  await assert.rejects(markAllNotificationsRead(() => active), { name: "AbortError" });
  assert.equal(calls, 1);
});

const chatNotice = (id, readAt = null) => ({
  ...notice(id), type: "CHAT_MESSAGE", targetType: "CHAT", targetId: "2", readAt
});
const pageIds = [
  "notification-page-list", "notification-read-all", "notification-summary",
  "notification-page-status", "notification-status-text", "notification-retry",
  "notification-login", "notification-notice"
];

test("鈴鐺開啟不標記已讀，點擊後等待單筆 PATCH 並保留其他未讀", async t => {
  const { nodes, paths } = setup(t, ["notify-button"]);
  const write = Promise.withResolvers();
  const patches = [];
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") { patches.push(path); return write.promise; }
    return Response.json([chatNotice("first"), chatNotice("second")]);
  });
  const { initNotificationMenu } = await import("../javascripts/notification/notificationMenu.js?menu-read-test");
  initNotificationMenu();
  await tick();
  nodes["notify-button"].click();
  await tick();
  assert.deepEqual(patches, []);
  const panel = document.body.children[0];
  const link = panel.querySelectorAll("button").find(node => node.textContent === "前往聊天室");
  link.click();
  link.click();
  await tick();
  assert.deepEqual(patches, ["/api/notifications/first/read"]);
  assert.deepEqual(paths, []);
  assert.equal(link.disabled, true);
  write.resolve(new Response(null, { status: 204 }));
  await tick();
  assert.deepEqual(paths, ["./messages.html?peerId=2"]);
  assert.equal(nodes["notify-button"].children[0].hidden, false);
  assert.equal(panel.querySelectorAll("span").filter(node => node.className === "ntou-notification-item-dot").length, 1);
});

test("鈴鐺單筆已讀成功移除最後一個紅點，已讀通知直接跳轉", async t => {
  const { nodes, paths } = setup(t, ["notify-button"]);
  let writes = 0;
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") { writes++; return new Response(null, { status: 204 }); }
    return Response.json([chatNotice("first")]);
  });
  const { initNotificationMenu } = await import("../javascripts/notification/notificationMenu.js?menu-last-test");
  initNotificationMenu();
  await tick();
  const panel = document.body.children[0];
  const link = () => panel.querySelectorAll("button").find(node => node.textContent === "前往聊天室");
  link().click();
  await tick();
  assert.equal(nodes["notify-button"].children[0].hidden, true);
  link().click();
  assert.equal(writes, 1);
  assert.equal(paths.length, 2);
});

test("鈴鐺 PATCH 失敗不跳轉、不清除紅點，保留重試操作", async t => {
  const { nodes, paths } = setup(t, ["notify-button"]);
  let writes = 0;
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") {
      writes++;
      return new Response(null, { status: 403 });
    }
    return Response.json([chatNotice("first")]);
  });
  const { initNotificationMenu } = await import("../javascripts/notification/notificationMenu.js?menu-error-test");
  initNotificationMenu();
  await tick();
  const panel = document.body.children[0];
  const link = panel.querySelectorAll("button").find(node => node.textContent === "前往聊天室");
  link.click();
  await tick();
  assert.equal(writes, 2);
  assert.deepEqual(paths, []);
  assert.equal(nodes["notify-button"].children[0].hidden, false);
  assert.equal(link.disabled, false);
  assert.match(panel.children[2].textContent, /CSRF/);
});

test("通知中心點擊連結後等待 PATCH，更新列表及未讀數量才跳轉", async t => {
  const { nodes, paths } = setup(t, pageIds);
  const write = Promise.withResolvers();
  const patches = [];
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") { patches.push(path); return write.promise; }
    return Response.json([chatNotice("first"), chatNotice("second")]);
  });
  await import("../javascripts/notification/notificationPage.js?page-link-test");
  await tick();
  const list = nodes["notification-page-list"];
  const item = list.children[0];
  const link = item.querySelectorAll("button").find(node => node.textContent === "前往聊天室");
  link.click();
  link.click();
  await tick();
  assert.deepEqual(patches, ["/api/notifications/first/read"]);
  assert.deepEqual(paths, []);
  assert.match(nodes["notification-summary"].textContent, /2 筆未讀/);
  write.resolve(new Response(null, { status: 204 }));
  await tick();
  assert.equal(list.children[0], item);
  assert.equal(item.querySelector("[data-notification-read]"), null);
  assert.ok(list.children[1].querySelector("[data-notification-read]"));
  assert.match(nodes["notification-summary"].textContent, /1 筆未讀/);
  assert.deepEqual(paths, ["./messages.html?peerId=2"]);
});

test("通知中心連結操作失敗保留未讀，404 不跳轉", async t => {
  const { nodes, paths } = setup(t, pageIds);
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") return new Response(null, { status: 404 });
    return Response.json([chatNotice("first")]);
  });
  await import("../javascripts/notification/notificationPage.js?page-link-error-test");
  await tick();
  nodes["notification-page-list"].querySelectorAll("button")[0].click();
  await tick();
  assert.deepEqual(paths, []);
  assert.match(nodes["notification-summary"].textContent, /1 筆未讀/);
  assert.match(nodes["notification-notice"].textContent, /不存在/);
  assert.equal(nodes["notification-read-all"].disabled, false);
});

test("通知連結的舊 PATCH 回應在 BFCache 返回後不可跳轉", async t => {
  const { nodes, paths, fire } = setup(t, pageIds);
  const write = Promise.withResolvers();
  let reads = 0;
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") return write.promise;
    return Response.json([chatNotice(++reads === 1 ? "first" : "new")]);
  });
  await import("../javascripts/notification/notificationPage.js?page-link-cache-test");
  await tick();
  nodes["notification-page-list"].querySelectorAll("button")[0].click();
  await tick();
  fire("pagehide");
  fire("pageshow");
  await tick();
  write.resolve(new Response(null, { status: 204 }));
  await tick();
  assert.deepEqual(paths, []);
  assert.match(nodes["notification-summary"].textContent, /1 筆未讀/);
});

test("通知紅點具有獨立顯示規則及定位，不受導覽列縮小時隱藏文字的規則影響", () => {
  const css = readFileSync(new URL("../notifications.css", import.meta.url), "utf8");
  const ocean = readFileSync(new URL("../ocean.css", import.meta.url), "utf8");
  // 靜態檢查 1100px 文字隱藏規則與通知紅點專用選擇器；實際像素位置由瀏覽器驗證。
  assert.match(ocean, /@media\(max-width:1100px\)[^\n]*\.market-actions button span\{display:none\}/);
  assert.match(ocean, /@media\(max-width:900px\)/);
  assert.match(css, /\.ntou-notification-button\s*\{\s*position:\s*relative/);
  assert.match(css, /\.ntou-notification-dot\s*\{\s*position:\s*absolute/);
  assert.match(css, /\.ntou-notification-dot:not\(\[hidden\]\)\s*\{\s*display:\s*block/);
  assert.match(css, /\.ntou-notification-dot\[hidden\]\s*\{\s*display:\s*none/);
});

test("通知中心內由鈴鐺點擊通知，成功後同步完整列表與紅點", async t => {
  const { nodes, paths } = setup(t, ["notify-button", ...pageIds]);
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") {
      assert.equal(path, "/api/notifications/first/read");
      return new Response(null, { status: 204 });
    }
    return Response.json([chatNotice("first")]);
  });
  const { initNotificationMenu } = await import("../javascripts/notification/notificationMenu.js");
  initNotificationMenu();
  await import("../javascripts/notification/notificationPage.js?menu-page-sync-test");
  await tick();
  const panel = document.body.children[0];
  panel.querySelectorAll("button").find(node => node.textContent === "前往聊天室").click();
  await tick();
  assert.equal(nodes["notify-button"].children[0].hidden, true);
  assert.match(nodes["notification-summary"].textContent, /0 筆未讀/);
  assert.equal(nodes["notification-read-all"].disabled, true);
  assert.deepEqual(paths, ["./messages.html?peerId=2"]);
});

test("鈴鐺已讀成功後忽略較早的 SSE 刷新查詢結果", async t => {
  const { nodes, streams, paths } = setup(t, ["notify-button"]);
  const oldRead = Promise.withResolvers();
  let reads = 0;
  t.mock.method(globalThis, "fetch", async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-Test", token: "mock" });
    if (options.method === "PATCH") return new Response(null, { status: 204 });
    return ++reads === 1 ? Response.json([chatNotice("first")]) : oldRead.promise;
  });
  const { initNotificationMenu } = await import("../javascripts/notification/notificationMenu.js?menu-stale-get-test");
  initNotificationMenu();
  await tick();
  streams[0]["auction-changed"]();
  await tick();
  document.body.children[0].querySelectorAll("button").find(node => node.textContent === "前往聊天室").click();
  await tick();
  assert.equal(nodes["notify-button"].children[0].hidden, true);
  oldRead.resolve(Response.json([chatNotice("first")]));
  await tick();
  assert.equal(nodes["notify-button"].children[0].hidden, true);
  assert.equal(paths.length, 1);
});
