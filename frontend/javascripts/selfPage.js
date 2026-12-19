import { loadBrowsingHistory } from "./mainArea/browsingHistory.js";
import { loadMyBids } from "./mainArea/myBids.js";
import { loadTrackingList } from "./mainArea/trackingList.js";
import { initSelfProducts, setProductFilter } from "./mainArea/selfProducts.js";
import { initShippingSettings } from "./mainArea/shippingSettings.js";

const ACTIVE_CLASSES = ["active", "fw-bold", "bg-primary", "text-white"];
const SECTION_IDS = [
  "self-review-section",
  "self-products-section",
  "self-shipping-section",
  "self-purchase-section",
  "self-sales-section",
  "self-history-section",
  "self-tracking-section",
  "self-bids-section",
];
const ACTION_LINK_IDS = [
  "self-review-link",
  "self-purchase-link",
  "self-sales-link",
  "self-history-link",
  "self-tracking-link",
  "self-bids-link",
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
  const filterButtons = document.querySelectorAll(".self-sidebar [data-filter]");
  filterButtons.forEach((button) => {
    button.addEventListener("click", () => {
      const filter = button.getAttribute("data-filter") || button.textContent.trim();
      switchSection("self-products-section", button);
      setProductFilter(filter);
    });
  });

  const historyLink = document.getElementById("self-history-link");
  historyLink.addEventListener("click", () => {
    switchSection("self-history-section", historyLink);
    void loadBrowsingHistory();
  });

  const bids = document.getElementById("self-bids-link");
  bids.addEventListener("click", () => {
    switchSection("self-bids-section", bids);
    void loadMyBids();
  });

  const tracking = document.getElementById("self-tracking-link");
  tracking.addEventListener("click", () => {
    switchSection("self-tracking-section", tracking);
    void loadTrackingList();
  });
  window.addEventListener("pageshow", (event) => {
    if (event.persisted && !document.getElementById("self-bids-section").hidden) {
      void loadMyBids();
    }
    if (event.persisted && !document.getElementById("self-history-section").hidden) {
      void loadBrowsingHistory();
    }
    if (event.persisted && !document.getElementById("self-tracking-section").hidden) {
      void loadTrackingList();
    }
  });

  const purchaseLink = document.getElementById("self-purchase-link");
  purchaseLink?.addEventListener("click", () => {
    switchSection("self-purchase-section", purchaseLink);
  });

  const reviewLink = document.getElementById("self-review-link");
  reviewLink?.addEventListener("click", () => {
    switchSection("self-review-section", reviewLink);
    document.dispatchEvent(new Event("review-open"));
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
  if (requestedView === "reviews") {
    document.getElementById("self-review-link")?.click();
  } else if (requestedView === "history") {
    document.getElementById("self-history-link").click();
  } else if (requestedView === "bids") {
    document.getElementById("self-bids-link").click();
  } else if (requestedView === "tracking") {
    document.getElementById("self-tracking-link").click();
  } else if (requestedView === "purchase") {
    document.getElementById("self-purchase-link")?.click();
  } else if (requestedView === "sales") {
    document.getElementById("self-sales-link")?.click();
  }
}

window.addEventListener("DOMContentLoaded", initSelfPage);
