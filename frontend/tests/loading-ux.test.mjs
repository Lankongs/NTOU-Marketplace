import test from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import {
  renderProductCardSkeletons,
  renderCartSkeleton,
  renderListSkeleton,
  markBusy,
  setRegionLoading,
  readMemberHint,
  writeMemberHint,
  clearMemberHint,
} from "../javascripts/loading/index.js";

const frontendRoot = new URL("../", import.meta.url);

function createMockElement(tagName = "div") {
  const attrs = new Map();
  const classes = new Set();
  const children = [];
  const el = {
    tagName: tagName.toUpperCase(),
    className: "",
    textContent: "",
    hidden: false,
    style: {},
    children,
    classList: {
      add: (...names) => names.forEach((n) => classes.add(n)),
      remove: (...names) => names.forEach((n) => classes.delete(n)),
      contains: (n) => classes.has(n),
    },
    setAttribute: (k, v) => attrs.set(k, String(v)),
    getAttribute: (k) => attrs.get(k) ?? null,
    append: (...nodes) => children.push(...nodes),
    appendChild: (node) => {
      children.push(node);
      return node;
    },
    replaceChildren: (...nodes) => {
      children.length = 0;
      children.push(...nodes);
    },
  };
  return el;
}

function withMockDocument(fn) {
  const prevDocument = globalThis.document;
  globalThis.document = {
    createElement: (tag) => createMockElement(tag),
  };
  try {
    return fn();
  } finally {
    if (prevDocument === undefined) delete globalThis.document;
    else globalThis.document = prevDocument;
  }
}

test("renderProductCardSkeletons renders expected cards and wrapCol mode", () => {
  withMockDocument(() => {
    const grid = createMockElement("div");
    renderProductCardSkeletons(grid, 4);
    assert.equal(grid.getAttribute("aria-busy"), "true");
    // 1 個 visually-hidden 狀態 + 4 張卡片
    assert.equal(grid.children.length, 5);
    assert.match(grid.children[1].className, /ntou-skeleton-card/);

    const row = createMockElement("div");
    renderProductCardSkeletons(row, 3, { wrapCol: true });
    assert.equal(row.children.length, 4);
    assert.equal(row.children[1].className, "col");
    assert.match(row.children[1].children[0].className, /ntou-skeleton-card/);
  });
});

test("renderCartSkeleton and renderListSkeleton render expected groups and rows", () => {
  withMockDocument(() => {
    const cartBox = createMockElement("div");
    renderCartSkeleton(cartBox, 2);
    assert.equal(cartBox.getAttribute("aria-busy"), "true");
    assert.equal(cartBox.children.length, 3);
    assert.match(cartBox.children[1].className, /ntou-skeleton-group/);

    const listBox = createMockElement("div");
    renderListSkeleton(listBox, 3);
    assert.equal(listBox.getAttribute("aria-busy"), "true");
    assert.equal(listBox.children.length, 4);
    assert.match(listBox.children[1].className, /ntou-skeleton-row/);
  });
});

test("pageState manages aria-busy, fade-in, and skeleton/content toggling", () => {
  const box = createMockElement("div");
  markBusy(box, true);
  assert.equal(box.getAttribute("aria-busy"), "true");
  markBusy(box, false);
  assert.equal(box.getAttribute("aria-busy"), "false");
  assert.equal(box.classList.contains("ntou-fade-in"), true);

  const skeletonEl = createMockElement("div");
  const contentEl = createMockElement("div");
  setRegionLoading({ skeletonEl, contentEl, loading: true });
  assert.equal(skeletonEl.hidden, false);
  assert.equal(contentEl.hidden, true);

  setRegionLoading({ skeletonEl, contentEl, loading: false });
  assert.equal(skeletonEl.hidden, true);
  assert.equal(contentEl.hidden, false);
  assert.equal(contentEl.classList.contains("ntou-fade-in"), true);
});

test("memberHint stores only non-sensitive display info and rejects ADMIN", () => {
  const store = new Map();
  const mockStorage = {
    getItem: (k) => store.get(k) ?? null,
    setItem: (k, v) => store.set(k, String(v)),
    removeItem: (k) => store.delete(k),
  };

  writeMemberHint({ account: "01157001", displayName: "海大同學", role: "MEMBER" }, mockStorage);
  assert.deepEqual(readMemberHint(mockStorage), { account: "01157001", displayName: "海大同學" });

  writeMemberHint({ account: "admin", role: "ADMIN" }, mockStorage);
  assert.equal(readMemberHint(mockStorage), null);

  writeMemberHint({ account: "01157002" }, mockStorage);
  assert.deepEqual(readMemberHint(mockStorage), { account: "01157002", displayName: "01157002" });
  clearMemberHint(mockStorage);
  assert.equal(readMemberHint(mockStorage), null);

  mockStorage.setItem("ntou_member_hint_v1", "{invalid-json");
  assert.equal(readMemberHint(mockStorage), null);
});

test("HTML pages load loading.css after ocean.css and defer Bootstrap bundle", () => {
  const htmlFiles = readdirSync(frontendRoot).filter((name) => name.endsWith(".html"));
  for (const file of htmlFiles) {
    const html = readFileSync(new URL(file, frontendRoot), "utf8");
    if (!html.includes("bootstrap.bundle.min.js")) continue;

    assert.match(html, /<script\b[^>]*\bdefer\b[^>]*bootstrap\.bundle\.min\.js/i, `${file} should defer bootstrap bundle`);
    assert.match(html, /<link\b[^>]*href=["'](?:\.\/)?loading\.css["'][^>]*>/i, `${file} should load loading.css`);
    assert.ok(html.indexOf("ocean.css") < html.indexOf("loading.css"), `${file} should load loading.css after ocean.css`);
  }
});

test("cardInfo.html hides detail area initially and provides skeleton", () => {
  const html = readFileSync(new URL("cardInfo.html", frontendRoot), "utf8");
  assert.match(html, /id=["']product-detail-skeleton["']/);
  assert.match(html, /id=["']product-detail-area["'][^>]*\bhidden\b/);
});

test("loading.css enables view-transition, elevates top-navbar, and respects prefers-reduced-motion", () => {
  const css = readFileSync(new URL("loading.css", frontendRoot), "utf8");
  assert.match(css, /@view-transition\s*\{/);
  assert.match(css, /#top-navbar\s*\{[^}]*position:\s*relative;[^}]*z-index:\s*1040;/s);
  assert.match(css, /prefers-reduced-motion:\s*reduce/);
});
