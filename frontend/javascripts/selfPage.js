import { initSelfProducts, setProductFilter } from "./mainArea/selfProducts.js";
import { initShippingSettings } from "./mainArea/shippingSettings.js";

const ACTIVE_CLASSES = ["active", "fw-bold", "bg-primary", "text-white"];
const SECTION_IDS = [
  "self-products-section",
  "self-shipping-section",
  "self-purchase-section",
  "self-sales-section",
];
const ACTION_LINK_IDS = [
  "self-purchase-link",
  "self-sales-link",
  "self-shipping-link",
];

/**
 * 切換右側顯示的內容區塊，並同步左側導覽列高亮狀態。
 */
function switchSection(targetSectionId, activeTrigger) {
  SECTION_IDS.forEach((sectionId) => {
    const section = document.getElementById(sectionId);
    if (section) section.hidden = sectionId !== targetSectionId;
  });

  document
    .querySelectorAll(".self-sidebar [data-filter]")
    .forEach((link) => link.classList.remove(...ACTIVE_CLASSES));

  ACTION_LINK_IDS.forEach((linkId) => {
    document.getElementById(linkId)?.classList.remove(...ACTIVE_CLASSES);
  });

  activeTrigger?.classList.add(...ACTIVE_CLASSES);
}

/**
 * 綁定左側側邊欄（商品分類、購買訂單、銷售訂單、運費設定）的切換事件。
 */
function bindSidebarNavigation() {
  const filterLinks = document.querySelectorAll(".self-sidebar .nav-link");
  filterLinks.forEach((link) => {
    link.addEventListener("click", (e) => {
      e.preventDefault();
      const filter = link.getAttribute("data-filter") || link.textContent.trim();
      switchSection("self-products-section", link);
      setProductFilter(filter);
    });
  });

  const purchaseLink = document.getElementById("self-purchase-link");
  purchaseLink?.addEventListener("click", () => {
    switchSection("self-purchase-section", purchaseLink);
  });

  const salesLink = document.getElementById("self-sales-link");
  salesLink?.addEventListener("click", () => {
    switchSection("self-sales-section", salesLink);
  });

  const shippingLink = document.getElementById("self-shipping-link");
  shippingLink?.addEventListener("click", () => {
    switchSection("self-shipping-section", shippingLink);
  });
}

function initSelfPage() {
  bindSidebarNavigation();
  initShippingSettings();
  initSelfProducts();

  // 下單後可透過 ?view=purchase 或 ?view=sales 自動開啟對應訂單頁籤。
  const requestedView = new URLSearchParams(window.location.search).get("view");
  if (requestedView === "purchase") {
    document.getElementById("self-purchase-link")?.click();
  } else if (requestedView === "sales") {
    document.getElementById("self-sales-link")?.click();
  }
}

window.addEventListener("DOMContentLoaded", initSelfPage);
