function createElement(tag, className, textContent = "") {
  const el = document.createElement(tag);
  if (className) el.className = className;
  if (textContent) el.textContent = textContent;
  return el;
}

function createPlaceholderLine(className) {
  return createElement("span", `placeholder ${className}`);
}

function createStatusLabel(label) {
  const status = createElement("span", "visually-hidden", label);
  status.setAttribute("role", "status");
  return status;
}

function createProductCardSkeleton() {
  const card = createElement("div", "card ntou-skeleton-card placeholder-glow");
  card.setAttribute("aria-hidden", "true");

  const img = createElement("div", "ntou-skeleton-img placeholder");
  const body = createElement("div", "card-body");

  const titleRow = createElement("div", "d-flex justify-content-between align-items-center mb-2 gap-2");
  titleRow.append(createPlaceholderLine("col-7"), createPlaceholderLine("col-3"));

  const tagsRow = createElement("div", "mb-2 d-flex gap-1");
  tagsRow.append(createPlaceholderLine("col-2"), createPlaceholderLine("col-3"));

  const desc1 = createElement("p", "card-text mb-1");
  desc1.append(createPlaceholderLine("col-11"));
  const desc2 = createElement("p", "card-text mb-2");
  desc2.append(createPlaceholderLine("col-8"));

  const price = createElement("p", "card-text mb-1");
  price.append(createPlaceholderLine("col-6"));

  const shipping = createElement("div");
  shipping.append(createPlaceholderLine("col-5"));

  body.append(titleRow, tagsRow, desc1, desc2, price, shipping);
  card.append(img, body);
  return card;
}

/**
 * 渲染商品卡片骨架（供首頁與個人商品管理頁共用）。
 */
export function renderProductCardSkeletons(
  container,
  count = 8,
  { label = "商品載入中…", wrapCol = false } = {},
) {
  if (!container) return;
  container.replaceChildren();
  container.setAttribute("aria-busy", "true");
  if (label) container.appendChild(createStatusLabel(label));

  const safeCount = Math.max(0, Number(count) || 0);
  for (let i = 0; i < safeCount; i++) {
    const card = createProductCardSkeleton();
    if (wrapCol) {
      const col = createElement("div", "col");
      col.appendChild(card);
      container.appendChild(col);
    } else {
      container.appendChild(card);
    }
  }
}

/**
 * 渲染購物車賣家分組骨架。
 */
export function renderCartSkeleton(
  container,
  groupCount = 2,
  { label = "正在載入購物車…" } = {},
) {
  if (!container) return;
  container.replaceChildren();
  container.setAttribute("aria-busy", "true");
  if (label) container.appendChild(createStatusLabel(label));

  const safeCount = Math.max(0, Number(groupCount) || 0);
  for (let g = 0; g < safeCount; g++) {
    const group = createElement("div", "ntou-skeleton-group placeholder-glow");
    group.setAttribute("aria-hidden", "true");

    const header = createElement("div", "d-flex align-items-center gap-2 pb-2 mb-3 border-bottom");
    header.append(createPlaceholderLine("col-4"));
    group.appendChild(header);

    for (let r = 0; r < 2; r++) {
      const row = createElement("div", "d-flex align-items-center gap-3 py-2");
      const thumb = createElement("div", "placeholder flex-shrink-0");
      thumb.style.width = "68px";
      thumb.style.height = "68px";

      const info = createElement("div", "flex-grow-1");
      const line1 = createElement("div", "mb-2");
      line1.append(createPlaceholderLine("col-7"));
      const line2 = createElement("div");
      line2.append(createPlaceholderLine("col-4"));
      info.append(line1, line2);

      const price = createPlaceholderLine("col-2");
      row.append(thumb, info, price);
      group.appendChild(row);
    }

    container.appendChild(group);
  }
}

/**
 * 渲染清單型骨架（供結帳頁、通知中心、聊天室、舉報頁共用）。
 */
export function renderListSkeleton(
  container,
  rowCount = 4,
  { label = "資料載入中…" } = {},
) {
  if (!container) return;
  container.replaceChildren();
  container.setAttribute("aria-busy", "true");
  if (label) container.appendChild(createStatusLabel(label));

  const safeCount = Math.max(0, Number(rowCount) || 0);
  for (let i = 0; i < safeCount; i++) {
    const row = createElement("div", "ntou-skeleton-row placeholder-glow");
    row.setAttribute("aria-hidden", "true");

    const title = createElement("div", "mb-2");
    title.append(createPlaceholderLine("col-5"));

    const sub = createElement("div");
    sub.append(createPlaceholderLine("col-9"));

    row.append(title, sub);
    container.appendChild(row);
  }
}
