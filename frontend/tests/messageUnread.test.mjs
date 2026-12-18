import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

async function setup(t, managedByChat, respond) {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const events = new Map();
  const dot = { hidden: true };
  const button = { querySelector: () => dot, setAttribute() {} };
  const listen = (name, callback) => {
    if (!events.has(name)) events.set(name, []);
    events.get(name).push(callback);
  };
  globalThis.document = { hidden: false, addEventListener: listen };
  globalThis.window = { addEventListener: listen };
  let calls = 0;
  t.mock.method(globalThis, "fetch", async path => {
    assert.equal(path, "/api/messages/unread");
    const result = respond(++calls);
    return typeof result === "number" ? Response.json({ totalUnread: result }) : result;
  });
  const module = await import("../javascripts/message/messageUnread.js?test=" + crypto.randomUUID());
  module.initMessageUnread(button, managedByChat);
  module.initMessageUnread(button, managedByChat);
  const fire = (name, event) => events.get(name)?.forEach(callback => callback(event));
  t.after(() => {
    fire("pagehide");
    delete globalThis.document;
    delete globalThis.window;
  });
  const advance = async (ms = 0) => {
    t.mock.timers.tick(ms);
    await new Promise(resolve => setImmediate(resolve));
    return calls;
  };
  return { module, dot, fire, advance, events };
}

test("共用導覽列提供聊天室入口，紅點與桌面文字使用不同元素", () => {
  const code = readFileSync(new URL("../javascripts/topArea/initTop.js", import.meta.url), "utf8");
  assert.match(code, /id="chat-button"[\s\S]*?<i data-message-unread[\s\S]*?hidden/);
  assert.match(code, /chatButton\.addEventListener\("click",[\s\S]*?location\.assign\("\.\/messages\.html"\)/);
  assert.match(code, /initNotificationMenu\(\)/);
});

test("登入才同步，背景暫停，返回頁面重新查詢，登出後清除", async t => {
  const { module, dot, fire, advance, events } = await setup(t, false, () => 2);
  assert.equal(events.get("visibilitychange").length, 1);
  assert.equal(await advance(5000), 0);
  module.setMessageUnreadMember(1);
  assert.equal(await advance(), 1);
  assert.equal(dot.hidden, false);
  document.hidden = true;
  fire("visibilitychange");
  assert.equal(await advance(20000), 1);
  document.hidden = false;
  fire("visibilitychange");
  assert.equal(await advance(), 2);
  fire("pagehide");
  assert.equal(dot.hidden, true);
  fire("visibilitychange");
  assert.equal(await advance(5000), 2);
  fire("pageshow", { persisted: true });
  assert.equal(await advance(5000), 2);
  module.setMessageUnreadMember(1);
  assert.equal(await advance(), 3);
  module.setMessageUnreadMember(null);
  assert.equal(dot.hidden, true);
  assert.equal(await advance(10000), 3);
});

test("聊天室共用統計，有其他未讀時保留紅點，零未讀時清除", async t => {
  const { module, dot, advance } = await setup(t, true, () => 0);
  module.setMessageUnreadMember(1);
  module.updateMessageUnread(3);
  assert.equal(dot.hidden, false);
  module.updateMessageUnread(1);
  assert.equal(dot.hidden, false);
  module.updateMessageUnread(0);
  assert.equal(dot.hidden, true);
  assert.equal(await advance(10000), 0);
});

test("失敗保留紅點並退避，401 清除且停止", async t => {
  const responses = [2, new Response(null, { status: 503 }), new Response(null, { status: 503 }),
    new Response(null, { status: 401 })];
  const { module, dot, advance } = await setup(t, false, index => responses[index - 1]);
  module.setMessageUnreadMember(1);
  await advance();
  assert.equal(await advance(5000), 2);
  assert.equal(dot.hidden, false);
  assert.equal(await advance(5000), 3);
  assert.equal(await advance(9999), 3);
  assert.equal(await advance(1), 4);
  assert.equal(dot.hidden, true);
  assert.equal(await advance(60000), 4);
});

test("登出後才完成的舊查詢不能重新點亮紅點", async t => {
  const pending = Promise.withResolvers();
  const { module, dot, advance } = await setup(t, false, () => pending.promise);
  module.setMessageUnreadMember(1);
  assert.equal(await advance(), 1);
  module.setMessageUnreadMember(null);
  pending.resolve(Response.json({ totalUnread: 5 }));
  assert.equal(await advance(10000), 1);
  assert.equal(dot.hidden, true);
});
