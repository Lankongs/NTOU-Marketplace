import { api } from '../auth/api.js';
import { initNotificationMenu } from '../notification/notificationMenu.js';
import { initMessageUnread } from '../message/messageUnread.js';
import { buildFilterNavigationUrl } from '../product/browseFilters.mjs';
import { DEFAULT_CATEGORY } from '../product/productCategories.mjs';

const CURRENT_CATEGORY = "last_page";
const NAV_HTML = `
  <nav class="ocean-bar" aria-label="主要導覽">
    <button type="button" id="category-toggle" aria-controls="home-categories" aria-expanded="true" aria-label="收合或展開分類" hidden><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M3 5H21M3 12H21M3 19H21"/></svg></button>
    <button type="button" id="to-home" title="回首頁">NTOU拍賣</button>
    <div class="market-search" role="search">
      <input id="cart-search" type="text" placeholder="搜尋商品" aria-label="商品搜尋">
      <button id="cart-search-button" type="button" aria-label="搜尋"><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M18 10A8 8 0 1 1 2 10A8 8 0 1 1 18 10M16 16L22 22"/></svg></button>
    </div>
    <div class="dropdown market-filter">
          <button
            class="btn btn-outline-dark dropdown-toggle"
            type="button"
            id="filterDropdown" aria-label="篩選" title="篩選"
            data-bs-toggle="dropdown"
            aria-expanded="false"
          >
            <svg aria-hidden="true" viewBox="0 0 24 24"><path d="M3 7h6m4 0h8M3 17h11m4 0h3M13 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M18 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0"/></svg> <span>篩選</span>
          </button>
          <ul class="dropdown-menu dropdown-menu-end" aria-labelledby="filterDropdown">
            <li><h6 class="dropdown-header">交易模式</h6></li>
            <li><button type="button" class="dropdown-item" data-filter-key="type" data-filter-value="">全部模式</button></li>
            <li><button type="button" class="dropdown-item" data-filter-key="type" data-filter-value="direct">直購</button></li>
            <li><button type="button" class="dropdown-item" data-filter-key="type" data-filter-value="auction">競標</button></li>
            <li><hr class="dropdown-divider" /></li>
            <li><h6 class="dropdown-header">商品狀態</h6></li>
            <li><button type="button" class="dropdown-item" data-filter-key="status" data-filter-value="">全部狀態</button></li>
            <li><button type="button" class="dropdown-item" data-filter-key="status" data-filter-value="selling">販售中</button></li>
            <li><button type="button" class="dropdown-item" data-filter-key="status" data-filter-value="sold">已售出</button></li>
            <li><hr class="dropdown-divider" /></li>
            <li><h6 class="dropdown-header">價格排序</h6></li>
            <li><button type="button" class="dropdown-item" data-filter-key="sort" data-filter-value="">預設排序</button></li>
            <li><button type="button" class="dropdown-item" data-filter-key="sort" data-filter-value="price_asc">價格由低到高</button></li>
            <li><button type="button" class="dropdown-item" data-filter-key="sort" data-filter-value="price_desc">價格由高到低</button></li>
            <li><hr class="dropdown-divider" /></li>
            <li><button type="button" class="dropdown-item text-danger" id="clear-product-filters">清除篩選條件</button></li>
          </ul>
        </div>
    <div class="market-actions">
      <button type="button" id="chat-button" aria-label="聊天室" title="聊天室"><i class="position-relative d-inline-flex" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M21 11a9 8 0 0 1-12 7.6L3 21l1.6-5A9 8 0 1 1 21 11M8 11h.2M12 11h.2M16 11h.2"/></svg><i data-message-unread class="position-absolute top-0 start-100 translate-middle rounded-circle bg-danger p-1" hidden></i></i><span>聊天室</span></button>
      <button type="button" id="notify-button" aria-label="通知" title="通知"><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M4 18H20L18 14V9A6 6 0 0 0 6 9V14ZM10 21H14"/></svg></button>
      <button type="button" id="shopping-cart-button" aria-label="購物車"><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M2 3H5L8 16H19L22 7H6M9 20H10M18 20H19"/></svg><span>購物車</span></button>
      <button type="button" id="list-products-button">＋ 刊登商品</button>
    </div>
    <div class="dropdown account">
      <button type="button" id="user-button" class="btn" aria-label="會員登入" aria-expanded="false">
        <span id="member-label">登入</span>
      </button>
      <ul class="dropdown-menu dropdown-menu-end" aria-labelledby="user-button">
        <li><a class="dropdown-item" href="./selfPage.html"><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M16 7a4 4 0 1 1-8 0 4 4 0 1 1 8 0M4 21a8 7 0 0 1 16 0"/></svg> 個人頁面</a></li>
        <li><a class="dropdown-item" href="./selfPage.html?view=tracking"><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M12 21L3 12C-2 4 7 0 12 6C17 0 26 4 21 12Z"/></svg> 我的收藏</a></li>
        <li><button type="button" id="setting-button" class="dropdown-item"><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M10 2h4l1 3 3 1 3-1 2 4-3 3 2 4-3 3-3-1-2 4h-4l-2-4-3 1-3-3 2-4-3-3 2-4 3 1 3-1zM16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0"/></svg> 設定</button></li>
        <li><hr class="dropdown-divider"></li>
        <li><button type="button" id="logout-button" class="dropdown-item text-danger" hidden><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M10 4H4v16h6M9 12h12m-5-5 5 5-5 5"/></svg> 登出</button></li>
      </ul>
    </div>
  </nav>
  <p id="auth-message" role="alert" hidden></p>
`;

function renderTopNav() {
  const container = document.getElementById("top-navbar");
  if (container) {
    container.innerHTML = NAV_HTML;
    // 只有首頁商品列表提供篩選，保留導覽列中搜尋框右側的位置。
    if (!document.querySelector("#main-area #cards-lists-area")) {
      container.querySelector(".market-filter")?.remove();
    }
  }
}

function bindNavEvents() {
  const categories = document.querySelector("#main-area .container-left");
  if (categories) {
    categories.id = "home-categories";
    const toggle = document.getElementById("category-toggle");
    toggle.hidden = false;
    function setOpen(open) {
      categories.hidden = !open;
      toggle.setAttribute("aria-expanded", String(open));
    }
    setOpen(!window.matchMedia("(max-width:991px)").matches);
    toggle.addEventListener("click", () => setOpen(categories.hidden));
  }

  // 頂層「主頁按鈕」：點擊回到 index.html（公開）
  const homeButton = document.getElementById("to-home");
  if (homeButton) {
    homeButton.addEventListener("click", () => {
      sessionStorage.setItem(CURRENT_CATEGORY, DEFAULT_CATEGORY);
      window.location.assign("./index.html");
    });
  }

  // 共用搜尋欄：把使用者輸入帶到首頁，首頁會用 keyword 呼叫後端。
  const searchInput = document.getElementById("cart-search");
  const searchButton = document.getElementById("cart-search-button");
  if (searchInput) {
    searchInput.value = new URLSearchParams(window.location.search).get("keyword") || "";
  }

  function submitSearch() {
    const keyword = searchInput?.value.trim() || "";
    // 新搜尋從全站開始，不沿用上一個分類；之後可再切換側邊欄縮小範圍。
    sessionStorage.setItem(CURRENT_CATEGORY, DEFAULT_CATEGORY);
    const params = new URLSearchParams();
    if (keyword) params.set("keyword", keyword);
    const query = params.toString();
    window.location.assign(`./index.html${query ? `?${query}` : ""}`);
  }

  searchButton?.addEventListener("click", submitSearch);
  searchInput?.addEventListener("keydown", (event) => {
    if (event.key === "Enter") {
      event.preventDefault();
      submitSearch();
    }
  });

  // 只調整被選中的篩選項目，保留其他條件與搜尋關鍵字。
  document.querySelectorAll("[data-filter-key]").forEach((button) => {
    button.addEventListener("click", () => {
      const keyword = searchInput?.value.trim() || "";
      const url = buildFilterNavigationUrl(window.location.search, {
        key: button.dataset.filterKey,
        value: button.dataset.filterValue,
        keyword,
      });
      window.location.assign(url);
    });
  });

  // 清除類型、狀態和排序，保留搜尋關鍵字（與既有行為一致）。
  document.getElementById("clear-product-filters")?.addEventListener("click", () => {
    const keyword = searchInput?.value.trim() || "";
    window.location.assign(buildFilterNavigationUrl(window.location.search, {
      clear: true,
      keyword,
    }));
  });

  // 頂層「刊登商品按鈕」：若已登入跳轉至 addProducts.html，非登入跳轉至 login.html
  const addButton = document.getElementById("list-products-button");
  if (addButton) {
    addButton.addEventListener("click", async () => {
      addButton.disabled = true;
      try {
        await api("/api/auth/me", { cache: "no-store" });
      } catch (error) {
        if (error.status === 401) window.location.assign("./login.html");
        else window.alert("無法確認登入狀態，請稍後再試。");
        return;
      } finally {
        addButton.disabled = false;
      }
      window.location.assign("./addProducts.html");
    });
  }

  // 頂層「購物車按鈕」：若已登入跳轉至 cart.html，非登入跳轉至 login.html
  const cartButton = document.getElementById("shopping-cart-button");
  if (cartButton) {
    cartButton.addEventListener("click", () => {
      window.location.assign("./cart.html");
    });
  }

  // 聊天室頁統一處理 Session 失效，入口不需另外查登入狀態。
  const chatButton = document.getElementById("chat-button");
  if (chatButton) {
    chatButton.addEventListener("click", () => {
      window.location.assign("./messages.html");
    });
  }

  const settingButton = document.getElementById("setting-button");
  if (settingButton) {
    settingButton.addEventListener("click", () => {
    });
  }

  const notifyButton = document.getElementById("notify-button");
  if (notifyButton) {
    notifyButton.addEventListener("click", () => {
    });
  }
}

async function checkAuth() {
  const path = window.location.pathname;
  // 通知及聊天室自行處理登入與連線錯誤。
  if (path.endsWith("/notifications.html") || path.endsWith("/messages.html")) return;
  // 檢查是否為公開頁面（index、cardInfo 或網站首頁根目錄）
  const isPublicPage =
    path.endsWith("/index.html") ||
    path.endsWith("/cardInfo.html") ||
    path === "/" ||
    path.endsWith("/frontend/");

  if (isPublicPage) return;

  // 支援示範模式（若帶有 ?demo=1 或 ?demo=multi 則放行）
  const demoParam = new URLSearchParams(window.location.search).get("demo");
  const form = document.getElementById("product-form-area");
  if (demoParam === "1" || demoParam === "multi") {
    if (form) form.hidden = false;
    return;
  }

  try {
    await api("/api/auth/me", { cache: "no-store" });
    if (form) form.hidden = false;
  } catch (error) {
    if (!form) return window.location.assign("./login.html");
    if (error.status === 401) return window.location.replace("./login.html");
    form.before("無法確認登入狀態，請重新整理頁面再試。");
  }
}


function init() {
  renderTopNav();
  bindNavEvents();
  initMessageUnread(document.getElementById("chat-button"), window.location.pathname.endsWith("/messages.html"));

  import('../auth/member.js');
  initNotificationMenu();
  checkAuth();
}


// 模組載入時立即執行渲染與綁定（由於 module script 具備 defer 特性，此時 DOM 已可存取）
if (document.readyState === "loading") {
  document.addEventListener("DOMContentLoaded", init);
} else {
  init();
}

export { init, renderTopNav, bindNavEvents };
