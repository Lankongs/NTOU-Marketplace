import test from "node:test";
import assert from "node:assert/strict";
import {
  buildProductFilters,
  getActiveFilterLabels,
  buildFilterNavigationUrl,
} from "../javascripts/product/browseFilters.mjs";

test("無條件時回傳空篩選；推薦不是商品標籤", () => {
  assert.deepEqual(buildProductFilters("", "推薦"), {});
  assert.deepEqual(getActiveFilterLabels({}), []);
});

test("搜尋關鍵字會去除前後空白並保留中文", () => {
  assert.deepEqual(buildProductFilters("?keyword=%20%E8%80%B3%E6%A9%9F%20"), { keyword: "耳機" });
});

test("分類、名稱搜尋、交易模式、狀態與價格排序可以組合", () => {
  const filters = buildProductFilters("?keyword=%E8%80%B3%E6%A9%9F&type=direct&status=selling&sort=price_asc", "電子");
  assert.deepEqual(filters, { keyword: "耳機", tag: "電子", type: "direct", status: "selling", sort: "price_asc" });
  assert.deepEqual(getActiveFilterLabels(filters), ["關鍵字：耳機", "分類：電子", "直購", "販售中", "價格由低到高"]);
});

test("競標、已售出、價格由高到低的文字正確", () => {
  const filters = buildProductFilters("?type=auction&status=sold&sort=price_desc");
  assert.deepEqual(getActiveFilterLabels(filters), ["競標", "已售出", "價格由高到低"]);
});

test("點選篩選只更新指定項目，其餘條件保留", () => {
  assert.equal(buildFilterNavigationUrl("?keyword=%E8%80%B3%E6%A9%9F&type=direct&status=selling", {
    key: "sort", value: "price_desc", keyword: "耳機",
  }), "./index.html?keyword=%E8%80%B3%E6%A9%9F&type=direct&status=selling&sort=price_desc");
});

test("點選全部模式只清除類型，不清除其他條件", () => {
  assert.equal(buildFilterNavigationUrl("?keyword=%E8%80%B3%E6%A9%9F&type=direct&status=selling&sort=price_asc", {
    key: "type", value: "", keyword: "耳機",
  }), "./index.html?keyword=%E8%80%B3%E6%A9%9F&status=selling&sort=price_asc");
});

test("清除篩選會保留關鍵字，但移除模式、狀態與排序", () => {
  assert.equal(buildFilterNavigationUrl("?keyword=%E8%80%B3%E6%A9%9F&type=auction&status=sold&sort=price_desc", { clear: true }),
    "./index.html?keyword=%E8%80%B3%E6%A9%9F");
});

test("清除全部條件不留下問號", () => {
  assert.equal(buildFilterNavigationUrl("?type=auction", { clear: true }), "./index.html");
});

test("篩選關鍵字使用 URLSearchParams 編碼，避免特殊字元破壞網址", () => {
  const url = buildFilterNavigationUrl("?type=direct", { key: "sort", value: "price_asc", keyword: "A&B + 中文" });
  assert.equal(new URL(url, "http://localhost:8080/").searchParams.get("keyword"), "A&B + 中文");
});

test("不支援的篩選值不傳給後端、不顯示為目前條件", () => {
  assert.deepEqual(buildProductFilters("?type=wrong&status=delisted&sort=popular"), {});
  assert.equal(buildFilterNavigationUrl("?type=wrong&sort=popular", { key: "status", value: "sold" }),
    "./index.html?status=sold");
});
