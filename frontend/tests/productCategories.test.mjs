import test from "node:test";
import assert from "node:assert/strict";
import {
  DEFAULT_CATEGORY,
  FALLBACK_CATEGORIES,
  fetchProductCategories,
  normalizeCategories,
  renderCategoryCheckboxes,
  renderCategorySidebar,
  resetCategoryCache,
} from "../javascripts/product/productCategories.mjs";

function createFakeDom() {
  const makeNode = (tag) => ({
    tagName: tag.toUpperCase(),
    className: "",
    href: "",
    type: "",
    name: "",
    id: "",
    value: "",
    autocomplete: "",
    htmlFor: "",
    checked: false,
    textContent: "",
    dataset: {},
    children: [],
    appendChild(child) {
      if (child.tagName === "#FRAGMENT") {
        this.children.push(...child.children);
      } else {
        this.children.push(child);
      }
      return child;
    },
    replaceChildren(...nodes) {
      this.children = [];
      for (const n of nodes) this.appendChild(n);
    },
  });

  const doc = {
    createElement: (tag) => makeNode(tag),
    createDocumentFragment: () => makeNode("#fragment"),
  };

  return { doc, makeNode };
}

test("normalizeCategories 會去空白、去重並排除預設分類「推薦」", () => {
  const result = normalizeCategories([" 推薦 ", " 二手書 ", "", null, "電子", "二手書", "生活用品"]);
  assert.deepEqual(result, ["二手書", "電子", "生活用品"]);
});

test("normalizeCategories 在無有效項目時回退預設清單", () => {
  assert.deepEqual(normalizeCategories(null), [...FALLBACK_CATEGORIES]);
  assert.deepEqual(normalizeCategories([]), [...FALLBACK_CATEGORIES]);
  assert.deepEqual(normalizeCategories([" ", DEFAULT_CATEGORY]), [...FALLBACK_CATEGORIES]);
});

test("fetchProductCategories 成功回傳並快取，失敗時回退且允許重試", async () => {
  resetCategoryCache();
  let calls = 0;
  globalThis.fetch = async (url) => {
    calls += 1;
    assert.equal(url, "/api/products/categories");
    return Response.json(["娛樂", "二手書", "生活用品"]);
  };

  const first = await fetchProductCategories();
  const second = await fetchProductCategories();
  assert.deepEqual(first, ["娛樂", "二手書", "生活用品"]);
  assert.deepEqual(second, ["娛樂", "二手書", "生活用品"]);
  assert.equal(calls, 1);

  resetCategoryCache();
  globalThis.fetch = async () => new Response("err", { status: 500 });
  const fallback = await fetchProductCategories();
  assert.deepEqual(fallback, [...FALLBACK_CATEGORIES]);

  // 失敗後快取已清除，下次可重試並取得新結果
  globalThis.fetch = async () => Response.json(["運動", "樂器"]);
  const retried = await fetchProductCategories();
  assert.deepEqual(retried, ["運動", "樂器"]);
});

test("renderCategorySidebar 正確建立側邊欄連結與 dataset", () => {
  const { doc, makeNode } = createFakeDom();
  const listEl = makeNode("ul");
  listEl.ownerDocument = doc;

  renderCategorySidebar(listEl, ["娛樂", "二手書"]);
  assert.equal(listEl.children.length, 2);
  assert.equal(listEl.children[0].className, "nav-items");
  assert.equal(listEl.children[0].children[0].textContent, "娛樂");
  assert.equal(listEl.children[0].children[0].dataset.category, "娛樂");
  assert.equal(listEl.children[1].children[0].textContent, "二手書");
  assert.equal(listEl.children[1].children[0].dataset.category, "二手書");
});

test("renderCategoryCheckboxes 正確勾選已選標籤並可保留舊資料非標準標籤", () => {
  const { doc, makeNode } = createFakeDom();
  const container = makeNode("div");
  container.ownerDocument = doc;

  renderCategoryCheckboxes(container, ["娛樂", "電子"], {
    inputName: "editProdTags",
    idPrefix: "edit-prod-tag",
    selectedTags: ["電子", "舊書"],
    preserveUnknownSelected: true,
  });

  const inputs = container.children.filter((el) => el.tagName === "INPUT");
  const labels = container.children.filter((el) => el.tagName === "LABEL");
  assert.deepEqual(inputs.map((i) => i.value), ["娛樂", "電子", "舊書"]);
  assert.deepEqual(inputs.map((i) => i.checked), [false, true, true]);
  assert.deepEqual(inputs.map((i) => i.id), ["edit-prod-tag-0", "edit-prod-tag-1", "edit-prod-tag-2"]);
  assert.deepEqual(labels.map((l) => l.htmlFor), ["edit-prod-tag-0", "edit-prod-tag-1", "edit-prod-tag-2"]);
  assert.deepEqual(labels.map((l) => l.textContent), ["娛樂", "電子", "舊書"]);
});
