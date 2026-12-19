import test from "node:test";
import { loadMyBids } from "../javascripts/mainArea/myBids.js";
import assert from "node:assert/strict";
import { normalizePurchaseOrders } from "../javascripts/mainArea/orderPurchaseAdapter.js";
import { normalizeSalesOrders } from "../javascripts/mainArea/orderSalesAdapter.js";
import { getNotificationOrderUrl } from "../javascripts/notification/notificationOrderLink.js";

for (const normalize of [normalizePurchaseOrders, normalizeSalesOrders]) {
  test(normalize.name + " 依得標資格區分交易，舊直購訂單仍可顯示", () => {
    const direct = { id: "o1", items: [{ productId: "p1", quantity: 1, unitPrice: 5 }] };
    const auction = { ...direct, id: "o2", auctionAwardId: "p1" };
    assert.deepEqual(normalize([direct, auction]).map(o => o.isAuction), [false, true]);
  });
}

test("降價與出價通知連到商品，得標通知仍前往下單", () => {
  const target = { targetId: "a/b", targetType: "PRODUCT" };
  for (const type of ["PRICE_DROP", "BID_UPDATED", "BID_PLACED"]) {
    assert.equal(getNotificationOrderUrl({ ...target, type }), "./cardInfo.html?id=a%2Fb");
  }
  assert.equal(getNotificationOrderUrl({ ...target, type: "AUCTION_WON" }), "./checkout.html?auction=a%2Fb");
});

test("我的競標紀錄依狀態切換，已刪除的場次連結至原始封存紀錄", async t => {
  const node = tag => ({
    tag, children: [],
    append(...nodes) { this.children.push(...nodes); },
    replaceChildren(...nodes) { this.children = nodes; }
  });
  const list = node("div");
  const filter = { value: "" };
  const original = globalThis.document;
  t.after(() => { globalThis.document = original; });
  globalThis.document = {
    createElement: node,
    getElementById: id => id === "bids-list" ? list : filter
  };
  t.mock.method(globalThis, "fetch", async path => {
    assert.equal(path, "/api/me/auctions");
    return Response.json(["active", "won", "lost"].map(state => ({
      state, name: "<書>", id: "a/b", available: state !== "lost", archiveId: state === "lost" ? "old&1" : null, price: 10
    })));
  });
  await loadMyBids();
  assert.equal(list.children.length, 3);
  for (const [state, label] of Object.entries({ active: "競標中", won: "已得標", lost: "未得標" })) {
    filter.value = state;
    filter.onchange();
    assert.equal(list.children.length, 1);
    const [info, badge] = list.children[0].children;
    assert.equal(badge.textContent, label);
    assert.equal(info.children[0].textContent, "<書>");
    assert.equal(info.children[0].href, state === "lost" ? "./cardInfo.html?id=a%2Fb&archive=old%261" : "./cardInfo.html?id=a%2Fb");
  }
});
