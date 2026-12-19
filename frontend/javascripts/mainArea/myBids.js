import { api } from "../auth/api.js";
import { formatDateTime, isSafeImageUrl } from "../product/productFormat.js";

const labels = { active: "競標中", won: "已得標", lost: "未得標" };
let version = 0;

function element(tag, classes, text) {
  const node = document.createElement(tag);
  node.className = classes;
  if (text != null) node.textContent = text;
  return node;
}

function row(item) {
  const card = element("article", "border rounded-3 p-3 mb-2 d-flex align-items-center gap-3");
  if (item.image && isSafeImageUrl(item.image)) {
    const image = element("img", "rounded object-fit-cover");
    image.width = image.height = 64;
    image.alt = "";
    image.loading = "lazy";
    image.src = item.image;
    card.append(image);
  }
  const info = element("div", "flex-grow-1 text-break");
  const name = element("a", "fw-bold", item.name);
  name.href = "./cardInfo.html?id=" + encodeURIComponent(item.id);
  if (item.archiveId) name.href += "&archive=" + encodeURIComponent(item.archiveId);
  else if (!item.available) name.href += "&history=1";
  const price = item.price == null ? "—" : "NT$ " + item.price.toLocaleString("zh-TW");
  info.append(name, element("div", "small mt-1", "競標價格 " + price),
    element("div", "text-secondary small", "結標時間 " + formatDateTime(item.endTime)));
  const badge = element("span", "badge " + (item.state === "won" ? "text-bg-success" :
    item.state === "active" ? "text-bg-primary" : "text-bg-secondary"), labels[item.state]);
  if (item.note) info.append(element("div", "small text-secondary", item.note));
  card.append(info, badge);
  return card;
}

export async function loadMyBids() {
  const request = ++version;
  const list = document.getElementById("bids-list");
  const filter = document.getElementById("bids-filter");
  filter.onchange = null;
  list.textContent = "競標紀錄載入中…";
  try {
    const items = await api("/api/me/auctions", { cache: "no-store" });
    if (request !== version) return;
    filter.onchange = () => {
      const visible = items.filter(item => !filter.value || item.state === filter.value);
      list.replaceChildren(...visible.map(row));
      if (!visible.length) list.textContent = filter.value ? "此分類尚無紀錄。" : "尚未參與競標。";
    };
    filter.onchange();
  } catch {
    if (request !== version) return;
    const retry = element("button", "btn btn-outline-secondary ms-2", "重試");
    retry.onclick = loadMyBids;
    list.replaceChildren("無法載入競標紀錄。", retry);
  }
}
