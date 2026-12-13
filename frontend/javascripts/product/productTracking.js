import { api } from "../auth/api.js";
import { requestWithCsrf } from "./productApi.js";

let generation = 0;

/** 每次商品重新渲染，都從後端取得追蹤狀態；舊請求不得覆蓋新畫面。 */
export async function setupTrackButtons(productId) {
  const current = ++generation;
  const buttons = [...document.querySelectorAll(".btn-track")];
  const path = `/api/products/${encodeURIComponent(productId)}/follow`;
  let following = false;
  let busy = true;
  let loaded = false;

  const setDisabled = (disabled) => buttons.forEach((button) => { button.disabled = disabled; });
  const render = () => buttons.forEach((button) => {
    const icon = button.querySelector("i");
    const text = button.querySelector(".track-text");
    if (icon) icon.className = following ? "bi bi-heart-fill text-danger me-1" : "bi bi-heart me-1";
    if (text) text.textContent = following ? "已追蹤商品" : "追蹤商品";
    button.classList.toggle("border-danger", following);
    button.classList.toggle("text-danger", following);
    button.setAttribute("aria-pressed", String(following));
  });
  const readState = (result) => {
    if (typeof result?.following !== "boolean") throw new Error("追蹤資料格式錯誤，請稍後再試。");
    return result.following;
  };
  const report = (error) => alert(error?.message || "無法連線，請稍後再試。");

  setDisabled(true);
  render();
  buttons.forEach((button) => {
    button.onclick = async () => {
      if (busy || current !== generation) return;
      busy = true;
      setDisabled(true);
      try {
        if (!loaded) {
          // 初次查詢失敗時，下一次點擊先重試查詢，避免猜測追蹤狀態。
          following = readState(await api(path, { cache: "no-store" }));
          loaded = true;
        } else {
          following = readState(await requestWithCsrf(path, { method: following ? "DELETE" : "PUT" }));
        }
        if (current === generation) render();
      } catch (error) {
        if (current === generation) report(error);
      } finally {
        busy = false;
        if (current === generation) setDisabled(false);
      }
    };
  });

  try {
    following = readState(await api(path, { cache: "no-store" }));
    loaded = true;
    if (current === generation) render();
  } catch (error) {
    if (current !== generation) return;
    if (error?.status === 401) {
      buttons.forEach((button) => {
        button.onclick = () => { alert("請先登入後再追蹤商品。"); };
      });
    } else {
      buttons.forEach((button) => {
        const text = button.querySelector(".track-text");
        if (text) text.textContent = "重試載入追蹤狀態";
      });
      report(error);
    }
  } finally {
    busy = false;
    if (current === generation) setDisabled(false);
  }
}
