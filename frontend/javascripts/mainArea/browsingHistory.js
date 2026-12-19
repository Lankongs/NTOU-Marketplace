import { api, post } from "../auth/api.js";
import { isSafeImageUrl } from "../product/productFormat.js";

let version = 0;

function productLink(product) {
  const link = document.createElement("a");
  link.className = "d-flex gap-3 align-items-center border-top py-3 text-decoration-none";
  link.href = "./cardInfo.html?id=" + encodeURIComponent(product.id);
  if (product.image && isSafeImageUrl(product.image)) {
    const image = document.createElement("img");
    image.width = image.height = 72;
    image.alt = "";
    image.className = "rounded object-fit-cover";
    image.loading = "lazy";
    image.onerror = () => image.remove();
    image.src = product.image;
    link.append(image);
  }
  const name = document.createElement("span");
  name.className = "fw-bold text-break";
  name.textContent = product.name || "未命名商品";
  const price = document.createElement("span");
  price.className = "ms-auto text-dark text-nowrap";
  const amount = product.type === "auction" ? product.currentPrice ?? product.startPrice : product.price;
  price.textContent = amount == null ? "" : "NT$ " + amount.toLocaleString("zh-TW");
  link.append(name, price);
  return link;
}

export async function loadBrowsingHistory() {
  const current = ++version;
  const list = document.getElementById("history-list");
  const clear = document.getElementById("history-clear");
  clear.hidden = true;
  list.textContent = "載入中…";
  try {
    const products = await api("/api/me/history");
    if (current !== version) return;
    if (!products.length) {
      list.textContent = "目前沒有可顯示的瀏覽紀錄。";
      return;
    }
    list.replaceChildren(...products.map(productLink));
    clear.hidden = false;
    clear.onclick = async () => {
      if (!confirm("確定清空所有瀏覽紀錄？此操作無法復原。")) return;
      clear.disabled = true;
      try {
        await post("/api/me/history/clear");
        await loadBrowsingHistory();
      } catch {
        alert("清空失敗，請稍後再試。");
      } finally {
        clear.disabled = false;
      }
    };
  } catch (error) {
    if (current === version) {
      list.textContent = error.status === 401 ? "請先登入。" : "載入失敗，請再點一次瀏覽紀錄。";
    }
  }
}
