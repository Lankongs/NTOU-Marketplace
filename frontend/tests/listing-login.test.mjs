import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";

const read = path => readFileSync(new URL(path, import.meta.url), "utf8");
const source = read("../javascripts/topArea/initTop.js");
const handlers = source.slice(source.indexOf("function bindNavEvents"), source.indexOf("function init()"));

function setup(status, search = "") {
  const redirects = [];
  const form = { hidden: true, before(text) { this.error = text; } };
  const button = { addEventListener(event, fn) { this[event] = fn; } };
  const location = {
    pathname: "/addProducts.html", search,
    assign: url => redirects.push(url),
    replace: url => redirects.push("replace:" + url),
  };
  const document = {
    getElementById: id => ({ "list-products-button": button, "product-form-area": form })[id],
    querySelector: () => null, querySelectorAll: () => [],
  };
  const check = runInNewContext(handlers + "\nbindNavEvents(); checkAuth", {
    document, window: { location, alert() {} }, URLSearchParams,
    api: async () => { if (status !== 200) throw { status }; },
  });
  return { button, form, redirects, check };
}

test("刊登表單初始隱藏", () => {
  assert.match(read("../addProducts.html"), /<div id="product-form-area" hidden>/);
});

for (const status of [401, 200, 503]) {
  test("刊登按鈕等待登入檢查 " + status, async () => {
    const { button, redirects } = setup(status);
    const pending = button.click();
    assert.equal(button.disabled, true);
    assert.deepEqual(redirects, []);
    await pending;
    assert.equal(button.disabled, false);
    assert.deepEqual(redirects, status === 401 ? ["./login.html"] : status === 200 ? ["./addProducts.html"] : []);
  });
  test("直接開啟刊登頁 " + status, async () => {
    const { form, redirects, check } = setup(status);
    const pending = check();
    assert.equal(form.hidden, true);
    await pending;
    assert.equal(form.hidden, status !== 200);
    assert.deepEqual(redirects, status === 401 ? ["replace:./login.html"] : []);
    if (status === 503) assert.ok(form.error);
  });
}
test("保留示範模式", async () => {
  const { form, check } = setup(401, "?demo=1");
  await check();
  assert.equal(form.hidden, false);
});
