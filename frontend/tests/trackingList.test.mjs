import test from "node:test";
import assert from "node:assert/strict";
import { loadTrackingList } from "../javascripts/mainArea/trackingList.js";

function node(tag) {
  return {
    tag, style: {}, children: [], isConnected: true,
    append(...items) { this.children.push(...items); },
    replaceChildren(...items) { this.children = items; },
    remove() { this.isConnected = false; },
  };
}

function setup(items, fail = false) {
  const list = node("div");
  const alerts = [];
  globalThis.document = { createElement: node, getElementById: () => list };
  globalThis.alert = message => alerts.push(message);
  globalThis.fetch = async (path, options) => {
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-CSRF", token: "test" });
    if (path === "/api/me/follows") return Response.json(items);
    assert.equal(options.method, "DELETE");
    assert.equal(path, "/api/products/p/follow");
    if (fail) return Response.json({ message: "失敗" }, { status: 500 });
    items = items.filter(item => item.productId !== "p");
    return Response.json({ following: false });
  };
  return { list, alerts };
}

test("active products link to details; removed products can still be unfollowed", async () => {
  const { list } = setup([{productId:"a", product:{name:"書",price:99}}, {productId:"p",product:null}]);
  await loadTrackingList();
  assert.equal(list.children[0].children[0].href, "./cardInfo.html?id=a");
  assert.equal(list.children[1].children[0].href, undefined);
  await list.children[1].children[1].onclick();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(list.children.length, 1);
  assert.equal(list.children[0].children[0].href, "./cardInfo.html?id=a");
});

test("failed removal keeps row and allows retry", async () => {
  const { list, alerts } = setup([{productId:"p",product:null}], true);
  await loadTrackingList();
  const row = list.children[0];
  await row.children[1].onclick();
  assert.equal(row.isConnected, true);
  assert.equal(row.children[1].disabled, false);
  assert.deepEqual(alerts, ["失敗"]);
});

test("empty list offers a link to browse", async () => {
  const { list } = setup([]);
  await loadTrackingList();
  assert.equal(list.children[1].href, "./index.html");
});
