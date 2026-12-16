import test from "node:test";
import assert from "node:assert/strict";
import { applyCatalogEvent } from "../javascripts/product/catalogSync.mjs";

test("upsert 更新既有商品並依 price_asc 重新排序", () => {
  const initial = [
    { id: "p1", type: "direct", name: "耳機", tags: ["電子"], status: "selling", price: 300 },
    { id: "p2", type: "direct", name: "滑鼠", tags: ["電子"], status: "selling", price: 500 },
  ];
  const event = {
    action: "upsert",
    productId: "p2",
    product: { id: "p2", type: "direct", name: "無線滑鼠", tags: ["電子"], status: "selling", price: 200 },
  };
  const result = applyCatalogEvent(initial, event, { tag: "電子", sort: "price_asc" });
  assert.equal(result.changed, true);
  assert.deepEqual(result.products.map((p) => p.id), ["p2", "p1"]);
  assert.equal(result.products[0].name, "無線滑鼠");
});

test("upsert 編輯後若不再符合目前分類標籤，會從列表移除", () => {
  const initial = [
    { id: "p1", type: "direct", name: "外套", tags: ["服飾"], status: "selling", price: 600 },
  ];
  const event = {
    action: "upsert",
    productId: "p1",
    product: { id: "p1", type: "direct", name: "外套", tags: ["運動"], status: "selling", price: 600 },
  };
  const result = applyCatalogEvent(initial, event, { tag: "服飾" });
  assert.equal(result.changed, true);
  assert.equal(result.products.length, 0);
});

test("upsert 新上架且符合篩選條件的商品會加入列表", () => {
  const initial = [
    { id: "p1", type: "auction", name: "單車", tags: ["運動"], status: "selling", currentPrice: 1000 },
  ];
  const event = {
    action: "upsert",
    productId: "p2",
    product: { id: "p2", type: "direct", name: "球拍", tags: ["運動"], status: "selling", price: 1500 },
  };
  const result = applyCatalogEvent(initial, event, { tag: "運動", sort: "price_desc" });
  assert.equal(result.changed, true);
  assert.deepEqual(result.products.map((p) => p.id), ["p2", "p1"]);
});

test("remove 事件會移除對應商品", () => {
  const initial = [
    { id: "p1", type: "direct", name: "耳機", tags: ["電子"], status: "selling", price: 300 },
  ];
  const result = applyCatalogEvent(initial, { action: "remove", productId: "p1" }, {});
  assert.equal(result.changed, true);
  assert.equal(result.products.length, 0);
});
