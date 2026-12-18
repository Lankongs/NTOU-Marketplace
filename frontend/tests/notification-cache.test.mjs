import test from "node:test";
import assert from "node:assert/strict";
import { markAllNotificationsRead } from "../javascripts/notification/notificationApi.js";

const tick = () => new Promise(resolve => setImmediate(resolve));
const notice = title => ({ id: title, type: "SYSTEM", title, content: title, readAt: null });

class NodeStub {
  children = [];
  dataset = {};
  style = {};
  classList = { add() {}, remove() {}, toggle() {} };
  isConnected = true;
  append(...nodes) { this.children.push(...nodes); }
  replaceChildren(...nodes) { this.children = nodes; }
  setAttribute() {}
  removeAttribute() {}
  addEventListener(name, callback) { this[name] = callback; }
  querySelectorAll() { return []; }
}

function setup(t, ids) {
  const nodes = Object.fromEntries(ids.map(id => [id, new NodeStub()]));
  const events = {};
  const streams = [];
  globalThis.document = {
    readyState: "complete", body: new NodeStub(), head: new NodeStub(),
    getElementById: id => nodes[id] || null,
    createElement: () => new NodeStub(),
    querySelectorAll: () => [],
    addEventListener() {}
  };
  globalThis.window = {
    addEventListener(name, callback) { (events[name] ??= []).push(callback); },
    dispatchEvent() {}
  };
  globalThis.EventSource = class {
    constructor() { streams.push(this); }
    addEventListener() {}
    close() { this.closed = true; }
  };
  const fire = name => events[name]?.forEach(fn => fn({ persisted: true }));
  t.after(() => {
    fire("pagehide");
    for (const key of ["document", "window", "EventSource"]) delete globalThis[key];
  });
  return { nodes, streams, fire };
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
