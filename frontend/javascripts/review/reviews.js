import { api, post } from "../auth/api.js";

const base = "/api/reviews";
const roleName = { SELLER: "賣家", BUYER: "買家", PRODUCT: "商品" };
const byId = id => document.getElementById(id);
const dateText = time => new Date(time).toLocaleString("zh-TW", {
  dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Taipei"
});

// 所有會員輸入一律以文字節點顯示。
function add(parent, tag, classes = "", text = "") {
  const el = document.createElement(tag);
  el.className = classes;
  el.textContent = text;
  parent.append(el);
  return el;
}

function button(parent, label, action, style = "outline-primary") {
  const el = add(parent, "button", "btn btn-sm btn-" + style, label);
  el.type = "button";
  el.addEventListener("click", action);
  return el;
}

function tabs(parent, options, current, select) {
  const group = add(parent, "div", "rv-actions");
  for (const [key, label] of Object.entries(options)) {
    const active = key === current;
    const el = button(group, label, () => select(key), active ? "primary" : "outline-secondary");
    el.setAttribute("aria-pressed", String(active));
  }
}

function score(rows) {
  if (!rows.length) return "尚無評價";
  const total = rows.reduce((sum, row) => sum + row.entry.rating, 0);
  return "★ " + (total / rows.length).toFixed(1) + "（" + rows.length + " 則）";
}

function summary(parent, rows) {
  const area = add(parent, "div", "rv-actions mb-3");
  for (const role of ["SELLER", "BUYER"]) {
    const stat = add(area, "div", "rv-stat", "作為" + roleName[role]);
    add(stat, "strong", "rv-stars", score(rows.filter(r => r.role === role)));
  }
}

function showEntry(parent, entry) {
  add(parent, "div", "rv-stars", "★".repeat(entry.rating) + "☆".repeat(5-entry.rating));
  for (const tag of entry.tags) add(parent, "span", "badge text-bg-light border me-1", tag);
  if (entry.comment) add(parent, "p", "", entry.comment);
}

function list(parent, rows) {
  let stars = 0;
  let limit = 5;
  const box = add(parent, "div");
  function draw() {
    box.replaceChildren();
    if (!rows.length) {
      add(box, "p", "rv-muted mt-3", "目前尚無評價。");
      return;
    }
    const controls = add(box, "div", "rv-actions");
    for (const n of [0,5,4,3,2,1]) {
      const count = rows.filter(r => !n || r.entry.rating === n).length;
      button(controls, (n ? n + " 星" : "全部") + " (" + count + ")", () => {
        stars = n;
        limit = 5;
        draw();
      }, n === stars ? "primary" : "outline-secondary");
    }
    const filtered = rows.filter(r => !stars || r.entry.rating === stars);
    if (!filtered.length) add(box, "p", "rv-muted mt-3", "沒有符合條件的評價。");
    for (const row of filtered.slice(0, limit)) {
      const card = add(box, "article", "rv-line");
      add(card, "strong", "", row.alias);
      add(card, "span", "rv-muted ms-2", dateText(row.createdAt) + (row.updatedAt ? " · 已編輯" : ""));
      showEntry(card, row.entry);
    }
    if (filtered.length > limit) button(box, "查看更多評價", () => {
      limit += 5;
      draw();
    }).classList.add("mt-3");
  }
  draw();
}

function dialog(title) {
  const root = add(document.body, "div", "modal fade");
  root.tabIndex = -1;
  root.setAttribute("aria-label", title);
  const pane = add(root, "div", "modal-dialog modal-dialog-centered modal-dialog-scrollable");
  const content = add(pane, "div", "modal-content");
  const header = add(content, "div", "modal-header");
  add(header, "h5", "modal-title fw-bold", title);
  const close = add(header, "button", "btn-close");
  close.type = "button";
  close.setAttribute("aria-label", "關閉");
  const body = add(content, "div", "modal-body");
  const footer = add(content, "div", "modal-footer");
  const modal = new bootstrap.Modal(root);
  const hide = () => modal.hide();
  close.onclick = hide;
  button(footer, "關閉", hide, "outline-secondary");
  root.addEventListener("hidden.bs.modal", () => {
    modal.dispose();
    root.remove();
  });
  modal.show();
  return { body, footer, hide };
}

function profile(rows, role) {
  const { body } = dialog("交易評價");
  summary(body, rows);
  const area = add(body, "div");
  function draw(key) {
    area.replaceChildren();
    tabs(area, { SELLER: "賣家評價", BUYER: "買家評價" }, key, draw);
    list(area, rows.filter(r => r.role === key));
  }
  draw(role);
}

document.addEventListener("review-product", async event => {
  const { id, type } = event.detail;
  const top = byId("review-summary");
  const section = byId("product-reviews");
  if (!top || top.dataset.loaded === id) return;
  top.dataset.loaded = id;
  try {
    const { items, seller } = await api(base + "/products/" + encodeURIComponent(id));
    top.replaceChildren();
    if (type === "direct") {
      section.hidden = false;
      section.replaceChildren();
      add(section, "h4", "fw-bold", "商品評價");
      add(section, "strong", "rv-stars", score(items));
      list(section, items);
      button(top, "商品 " + score(items), () => section.scrollIntoView({ behavior: "smooth" }), "light");
    }
    button(top, "賣家 " + score(seller.filter(r => r.role === "SELLER")) + " ›",
      () => profile(seller, "SELLER"), "link");
  } catch {
    delete top.dataset.loaded;
    top.textContent = "暫時無法取得評價。";
  }
});

function field(parent, target, previous) {
  const box = add(parent, "fieldset", "rv-line");
  add(box, "legend", "fs-6 fw-bold", target.name + (target.productId ? " · 商品符合描述程度" : "交易評價"));
  let rating = previous?.rating || 0;
  const group = add(box, "div");
  const stars = [1,2,3,4,5].map(n => {
    const star = add(group, "button", "rv-pick");
    star.type = "button";
    star.setAttribute("aria-label", n + " 顆星");
    star.onclick = () => {
      rating = n;
      paint();
    };
    return star;
  });
  function paint() {
    stars.forEach((s, i) => {
      s.textContent = i < rating ? "★" : "☆";
      s.setAttribute("aria-pressed", String(i + 1 === rating));
    });
  }
  paint();
  const selected = new Set(previous?.tags || []);
  const choices = add(box, "div", "rv-actions");
  function renderTags() {
    choices.replaceChildren();
    for (const tag of target.options) {
      const active = selected.has(tag);
      const el = button(choices, tag, () => {
        if (active) selected.delete(tag);
        else selected.add(tag);
        renderTags();
      }, active ? "primary" : "outline-secondary");
      el.disabled = !active && selected.size >= 3;
      el.setAttribute("aria-pressed", String(active));
    }
  }
  renderTags();
  const input = add(box, "textarea", "form-control");
  input.setAttribute("aria-label", target.name + "評論");
  input.placeholder = "分享交易經驗（選填，請勿留下個資）";
  input.maxLength = 500;
  input.value = previous?.comment || "";
  const count = add(box, "div", "rv-muted text-end");
  input.oninput = () => { count.textContent = input.value.length + " / 500"; };
  input.oninput();
  return () => {
    if (!rating) {
      stars[0].focus();
      throw new Error("請為「" + target.name + "」選擇星等。");
    }
    return { productId: target.productId, rating, comment: input.value, tags: [...selected] };
  };
}

function edit(ticket) {
  const { saved, deadline, targets, orderId } = ticket;
  const { body, footer, hide } = dialog(saved ? "修改評價" : "評價此次交易");
  add(body, "strong", "", ticket.title);
  add(body, "p", "rv-muted mt-2", "每項星等必填，標籤最多選 3 個。送出後立即公開，" +
    dateText(deadline) + " 前可重複修改。");
  const read = targets.map(t => field(body, t, saved?.entries.find(e => e.productId === t.productId)));
  const error = add(footer, "div", "text-danger small me-auto");
  error.setAttribute("role", "alert");
  const send = button(footer, saved ? "儲存修改" : "送出評價", async () => {
    send.disabled = true;
    try {
      const entries = read.map(get => get());
      await post(base + "/orders/" + encodeURIComponent(orderId), { version: saved?.version ?? null, entries });
      hide();
      refresh();
    } catch (e) {
      error.textContent = e.message;
      send.disabled = false;
    }
  }, "primary");
}

function view(saved) {
  const { body } = dialog("已送出的評價");
  add(body, "small", "rv-muted", dateText(saved.createdAt) + (saved.updatedAt ? " · 已編輯" : ""));
  for (const entry of saved.entries) {
    const area = add(body, "div", "rv-line");
    add(area, "strong", "", entry.name);
    showEntry(area, entry);
  }
}

function actions(parent, t) {
  if (t.saved) button(parent, "查看評價", () => view(t.saved));
  if (t.open && Date.parse(t.deadline) > Date.now()) {
    const days = Math.ceil((Date.parse(t.deadline) - Date.now()) / 86400000);
    button(parent, t.saved ? "修改評價" : t.role === "BUYER" ? "評價買家" : "立即評價",
      () => edit(t), "primary");
    const note = add(parent, "span", days <= 3 ? "small text-danger" : "rv-muted",
      (t.saved ? "修改" : "評價") + "剩餘 " + days + " 天");
    note.title = dateText(t.deadline);
  } else if (t.deadline && !t.saved) {
    button(parent, "評價已過期", () => {}, "outline-secondary").disabled = true;
  }
}

let tab = new URLSearchParams(location.search).get("tab") === "pending" ? "pending" : "received";
let role = "all";
function mine(data) {
  const root = byId("my-reviews");
  root.replaceChildren();
  summary(root, data.received);
  const pending = data.orders.filter(t => t.open && !t.saved && Date.parse(t.deadline)>Date.now());
  tabs(root, { received: "收到的評價", given: "給出的評價", pending: "待評價 (" + pending.length + ")" },
    tab, key => { tab = key; role = "all"; mine(data); });
  tabs(root, { all: "全部身分", SELLER: "作為賣家", BUYER: "作為買家" },
    role, key => { role = key; mine(data); });
  if (tab === "received") {
    list(root, data.received.filter(r => role === "all" || r.role === role)
      .map(r => ({ ...r, alias: r.alias + " · 給我的" + roleName[r.role] + "評價" })));
    return;
  }
  const orders = (tab === "pending" ? pending : data.orders.filter(t => t.saved))
    .filter(t => role === "all" || t.role !== role);
  if (!orders.length) add(root, "p", "rv-muted mt-3", tab === "pending" ? "目前沒有待評價訂單。" : "尚無給出的評價。");
  for (const t of orders) {
    const card = add(root, "article", "rv-line");
    add(card, "strong", "", t.title);
    add(card, "div", "rv-muted", "評價" + roleName[t.role] + " · 訂單 #" + t.orderId);
    if (t.saved) {
      add(card, "small", "rv-muted", dateText(t.saved.createdAt) + (t.saved.updatedAt ? " · 已編輯" : ""));
      for (const e of t.saved.entries) {
        add(card, "div", "mt-2 fw-semibold", e.name);
        showEntry(card,e);
      }
    }
    actions(add(card, "div", "rv-actions"),t);
  }
}

// 合併同一輪訂單卡片的查詢，每位交易對象只讀取一次。
let timer;
let generation = 0;
function refresh() {
  clearTimeout(timer);
  const current = ++generation;
  timer = setTimeout(async () => {
    const root = byId("my-reviews");
    const cards = [...document.querySelectorAll("order-review")];
    if (!root || (!cards.length && byId("self-review-section").hidden)) return;
    try {
      const data = await api(base + "/me");
      if (current !== generation) return;
      mine(data);
      const peers = new Map();
      for (const card of cards) {
        const t = data.orders.find(o => o.orderId === card.dataset.id);
        if (!t) continue;
        card.replaceChildren();
        const label = roleName[t.role];
        const link = button(card, label + "評價載入中", () => {}, "outline-secondary");
        link.disabled = true;
        actions(card, t);
        if (!peers.has(t.peer)) peers.set(t.peer, api(base + "/users/" + t.peer));
        peers.get(t.peer).then(rows => {
          link.textContent = label + " " + score(rows.filter(r => r.role === t.role)) + " ›";
          link.disabled = false;
          link.onclick = () => profile(rows,t.role);
        }).catch(() => { link.textContent = "暫時無法取得星等"; });
      }
    } catch (e) {
      if (current !== generation) return;
      for (const area of [root, ...cards]) {
        area.textContent = "無法載入評價。";
        button(area, "重試", refresh);
      }
    }
  }, 40);
}
customElements.define("order-review", class extends HTMLElement {
  connectedCallback() { refresh(); }
});
document.addEventListener("review-open", refresh);
window.addEventListener("pageshow", e => { if (e.persisted) refresh(); });
