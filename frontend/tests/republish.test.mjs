import test from "node:test";
import assert from "node:assert/strict";

test("重新刊登帶入原起標價、圖片及零分鐘限制，清空時間並送至專屬端點", async () => {
  const nodes = {};
  const make = value => ({
    value, addEventListener(event, fn) { this[event] = fn; },
    after() {}, before() {}, focus() {}
  });
  const types = [make("direct"), make("auction")];
  const tags = [make("電子"), make("娛樂")];
  const shipping = [make("校內面交"), make("郵寄包裹")];
  const form = make();
  form.querySelectorAll = () => shipping;
  form.querySelector = () => make();
  const area = {
    querySelector: s => s === "#product-listing-form" ? form : s.includes(":checked") ?
      types.find(t => t.checked) : null,
    querySelectorAll: s => s.includes("listingType") ? types :
      s.includes(":checked") ? tags.filter(t => t.checked) : tags
  };
  const el = id => nodes[id] ??= make("");
  globalThis.document = {
    createElement: () => make(),
    getElementById: id => id === "product-form-area" ? area : el(id),
    querySelectorAll: () => shipping.filter(s => s.checked)
  };
  globalThis.location = { search: "?republish=old", assign() {} };
  globalThis.window = { ...make(), location };
  globalThis.alert = () => {};
  const requests = [];
  globalThis.fetch = async (path, options) => {
    if (path === "/api/auth/me") return Response.json({ user: {} });
    if (path === "/api/auth/csrf") return Response.json({ headerName: "X-CSRF", token: "t" });
    if (path === "/api/products/mine") return Response.json([{
      id:"old", type:"auction", status:"delisted", name:"鍵盤", desc:"說明", startPrice:20,
      currentPrice:100, bidIncrement:5, restrictedMinutes:0, image:"/api/products/images/img",
      shipping:["郵寄包裹"], tags:["電子"], endTime:"2020-01-01T12:00"
    }]);
    requests.push([path, JSON.parse(options.body)]);
    return Response.json({ id:"new" });
  };
  await import("../javascripts/listProducts.js");
  window.load();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(form.hidden, false);
  assert.equal(el("auction-end-time").value, "");
  assert.equal(el("prod-image").required, false);
  el("auction-end-time").value = new Date(Date.now() + 3600000).toISOString();
  await form.submit({preventDefault() {}});
  assert.equal(requests.length, 1);
  const [[url, body]] = requests;
  assert.equal(url, "/api/products/old/republish");
  assert.equal(body.startPrice, 20);
  assert.equal(body.restrictedMinutes, 0);
  assert.equal(body.image, "/api/products/images/img");
  assert.deepEqual(body.shipping, ["郵寄包裹"]);
  assert.deepEqual(body.tags, ["電子"]);
  assert.equal(body.id, undefined);
});
