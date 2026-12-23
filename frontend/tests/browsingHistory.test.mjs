import test from "node:test";
import assert from "node:assert/strict";
import { loadBrowsingHistory } from "../javascripts/mainArea/browsingHistory.js";

test("history links to details and requires confirmation before clearing", async () => {
  const list = { replaceChildren(...rows) { this.rows = rows; } };
  const clear = {};
  globalThis.document = {
    getElementById: id => id === "history-list" ? list : clear,
    createElement: () => ({ append(...children) { this.children = children; } }),
  };
  let items = [{ id: "a&b", name: "課本", price: 100 }];
  globalThis.fetch = async (path, options) => {
    if (path === "/api/me/history") return Response.json(items);
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-CSRF", token: "test" });
    assert.equal(path, "/api/me/history/clear");
    assert.equal(options.method, "POST");
    assert.equal(options.headers["X-CSRF"], "test");
    items = [];
    return Response.json(true);
  };
  await loadBrowsingHistory();
  assert.equal(list.rows[0].href, "./cardInfo.html?id=a%26b");
  assert.equal(list.rows[0].children[0].textContent, "課本");
  globalThis.confirm = () => false;
  await clear.onclick();
  assert.equal(items.length, 1);
  globalThis.confirm = () => true;
  await clear.onclick();
  assert.equal(items.length, 0);
  assert.equal(clear.hidden, true);
  assert.match(list.textContent, /目前沒有/);
});
