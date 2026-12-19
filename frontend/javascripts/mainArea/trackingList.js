import { api } from "../auth/api.js";
import { requestWithCsrf } from "../product/productApi.js";
import { isSafeImageUrl, formatDateTime } from "../product/productFormat.js";

let version = 0;
const removing = new Set();

function element(tag, classes, text) {
  const node = document.createElement(tag);
  node.className = classes;
  if (text != null) node.textContent = text;
  return node;
}

function renderItem({ productId, product, createdAt, held, archiveId }) {
  const row = element("article", "d-flex flex-wrap align-items-center gap-3 border-top py-3");
  const link = element(product ? "a" : "div", "d-flex flex-grow-1 align-items-center gap-3 text-decoration-none text-dark");
  if (product) {
    link.href = "./cardInfo.html?id=" + encodeURIComponent(productId);
    if (archiveId) link.href += "&archive=" + encodeURIComponent(archiveId);
    else if (product.status === "delisted") link.href += "&history=1";
  }
  const thumb = element("div", "rounded bg-light d-flex align-items-center justify-content-center flex-shrink-0");
  thumb.style.cssText = "width:80px;height:80px";
  thumb.append(element("i", "bi bi-image text-secondary fs-3"));
  if (product?.image && isSafeImageUrl(product.image)) {
    const image = element("img", "w-100 h-100 rounded object-fit-cover");
    image.alt = "";
    image.loading = "lazy";
    image.onerror = () => thumb.replaceChildren(element("i", "bi bi-image text-secondary fs-3"));
    image.src = product.image;
    thumb.replaceChildren(image);
  }
  const info = element("div", "text-break");
  info.append(element("h3", "h6 fw-bold mb-1", product?.name || "商品已下架或移除"));
  if (product) {
    const auction = product.type === "auction";
    const price = auction ? product.currentPrice ?? product.startPrice : product.price;
    const ended = auction && Date.parse(product.endTime) <= Date.now();
    const soldOut =
      product.status === "sold" ||
      (!auction && product.quantity != null && Number(product.quantity) <= 0);
    const status = archiveId ? "已刪除" : held ? "競標暫停中" :
      product.status === "delisted" ? (ended ? "已結束 · 已下架" : "已下架") :
      soldOut ? (auction ? "已結標 · 已售出" : "已售出") :
      ended ? "等待結標" : auction ? "競標中" : "直購 · 販售中";
    info.append(element("div", "fw-semibold", status + (price == null ? "" : " · NT$" + price.toLocaleString("zh-TW"))));
  }
  info.append(element("div", "small text-muted mt-1", "追蹤於 " + formatDateTime(createdAt)));
  link.append(thumb, info);
  const button = element("button", "btn btn-outline-danger btn-sm ms-auto", "取消追蹤");
  button.type = "button";
  button.disabled = removing.has(productId);
  button.onclick = async () => {
    if (removing.has(productId)) return;
    removing.add(productId);
    button.disabled = true;
    try {
      await requestWithCsrf("/api/products/" + encodeURIComponent(productId) + "/follow", { method: "DELETE" });
      row.remove();
    } catch (error) {
      alert(error?.message || "無法取消追蹤，請稍後再試。");
    } finally {
      removing.delete(productId);
      button.disabled = false;
      if (!row.isConnected) void loadTrackingList();
    }
  };
  row.append(link, button);
  return row;
}

export async function loadTrackingList() {
  const current = ++version;
  const list = document.getElementById("tracking-list");
  list.textContent = "正在載入追蹤清單…";
  try {
    const items = await api("/api/me/follows", { cache: "no-store" });
    if (current !== version) return;
    if (items.length) {
      list.replaceChildren(...items.map(renderItem));
    } else {
      const browse = element("a", "btn btn-outline-primary btn-sm", "逛逛商品");
      browse.href = "./index.html";
      list.replaceChildren(element("p", "text-muted", "還沒有追蹤商品。在商品頁點愛心，就能在這裡找到它。"), browse);
    }
  } catch (error) {
    if (current !== version) return;
    const login = error?.status === 401;
    const action = element(login ? "a" : "button", "btn btn-outline-primary btn-sm", login ? "前往登入" : "重新載入");
    if (login) action.href = "./login.html";
    else action.onclick = loadTrackingList;
    list.replaceChildren(element("p", "text-muted", login ? "請先登入以查看追蹤清單。" : "追蹤清單載入失敗。"), action);
  }
}
