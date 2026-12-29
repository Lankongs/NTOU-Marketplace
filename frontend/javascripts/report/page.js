import { compressImageFile } from '../product/productImageUpload.js';
import { api, post } from '../auth/api.js';
import { labels, submission, decision } from './model.mjs';
import { renderListSkeleton, markBusy } from '../loading/index.js';

const admin = document.body.dataset.mode === 'admin';
const root = document.querySelector('#content');
const tabs = document.querySelector('#tabs');
const notice = document.querySelector('#notice');
const params = new URLSearchParams(location.search);
const base = '/api/admin/';
const date = value => value ? new Date(value).toLocaleString('zh-TW') : '—';
const encode = encodeURIComponent;
const productStatusLabels = { selling: '販售中', delisted: '已下架', sold: '已售出', deleted: '已刪除' };
const productTypeLabels = { direct: '直購', auction: '競標' };
const shippingLabels = { meet: '面交', seven: '7-11', family: '全家', post: '郵寄' };
let generation = 0;

function add(parent, tag, value, style = '') {
  const el = document.createElement(tag);
  el.className = style;
  el.textContent = value;
  parent.append(el);
  return el;
}

function card(title) {
  const el = add(root, 'article', '', 'card p-4 mb-3 shadow-sm border-0');
  add(el, 'h2', title, 'h5 mb-3');
  return el;
}

function info(value, danger = false) {
  notice.className = 'alert ' + (danger ? 'alert-danger' : 'alert-success');
  notice.textContent = value;
  notice.scrollIntoView({ block: 'nearest' });
}

function failure(error) {
  if (error.status === 413) return info("每張圖片最多 5 MB，整份舉報最多 16 MB。", true);
  info(error.status === 409 ? '案件重複或狀態已改變，請重新查詢。' :
    error.status === 403 ? '無操作權限或無法驗證交易關聯。' : error.message, true);
}

function button(el, label, fn, style = 'outline-primary') {
  const b = add(el, 'button', label, 'btn btn-sm me-2 mb-2 btn-' + style);
  b.type = 'button';
  b.onclick = async () => {
    b.disabled = true;
    try { await fn(); } catch (e) { failure(e); }
    finally { b.disabled = false; }
  };
  return b;
}

function field(el, title, tag, max) {
  const label = add(el, 'label', title, 'd-block mb-3');
  const input = add(label, tag, '', 'form-control mt-1');
  if (max) input.maxLength = max;
  return input;
}

function option(select, text, value) {
  add(select, 'option', text).value = value;
}

async function show(load, page = 0) {
  const token = ++generation;
  renderListSkeleton(root, 3);
  let render;
  try { render = await load(page); }
  catch (e) {
    if (token === generation) { markBusy(root, false); root.textContent = '無法載入資料'; failure(e); }
    return;
  }
  if (token !== generation) return;
  root.replaceChildren();
  markBusy(root, false);
  const count = render();
  if (count === 0) add(root, 'p', '本頁沒有紀錄。');
  if (page) button(root, '上一頁', () => show(load, page - 1));
  if (count === 20) button(root, '下一頁', () => show(load, page + 1));
}

function newReport() {
  ++generation;
  root.replaceChildren();
  const el = card('選擇關聯交易');
  const key = field(el, '交易類別', 'select');
  option(key, '訂單', 'orderId');
  option(key, '競標商品（含已下架商品）', 'productId');
  if (params.has('productId')) key.value = 'productId';
  const id = field(el, '交易編號', 'input', 100);
  id.value = params.get(key.value) || '';
  const verify = button(el, '驗證交易', async () => {
    const source = key.value;
    const ref = id.value.trim();
    if (!ref) throw new Error('請填寫交易編號。');
    const types = await api('/api/reports/eligibility?' + new URLSearchParams({ [source]: ref }));
    if (source !== key.value || ref !== id.value.trim()) return;
    verify.hidden = key.disabled = id.disabled = true;
    const type = field(el, '違規類型', 'select');
    types.forEach(t => option(type, labels[t], t));
    const desc = field(el, '說明（最多 2,000 字）', 'textarea', 2000);
    const evidence = field(el, '文字證據（最多 3,000 字，請勿附上密碼或完整金融資訊）', 'textarea', 3000);
    const images = field(el, '證據圖片（選填，最多 3 張，每張 5 MB）', 'input');
    // 文字證據維持必填，圖片與案件一併送出，避免上傳到公開商品圖庫。
    images.type = 'file';
    images.multiple = true;
    images.accept = 'image/jpeg,image/png,image/webp';
    button(el, '送出舉報', async () => {
      const body = submission(source, ref, type.value, desc.value, evidence.value);
      const files = Array.from(images.files || []);
      if (files.length > 3) throw new Error('證據圖片最多 3 張。');
      if (!files.length) {
        await post('/api/reports', body);
      } else {
        // multipart 邊界交給瀏覽器，沿用原本的 Session 和 CSRF 標頭。
        const data = new FormData();
        for (const [name, value] of Object.entries(body)) {
          if (value != null) data.append(name, value);
        }
        for (const file of files) data.append('images', await compressImageFile(file));
        const csrf = await api('/api/auth/csrf');
        await api('/api/reports/attachments', {
          method: 'POST', headers: { [csrf.headerName]: csrf.token }, body: data
        });
      }
      info('已送出，等待管理員審核。');
      await show(reports());
    }, 'primary');
    button(el, '重新選擇', newReport);
  });
  if (id.value) verify.click();
}

function evidenceImages(el, report) {
  const path = (admin ? base : '/api/') + 'reports/' + encode(report.id) + '/images/';
  for (const id of report.evidenceImageIds || []) {
    const link = add(el, 'a', '', 'd-inline-block me-2 mb-2');
    link.href = path + encode(id);
    link.target = '_blank';
    link.rel = 'noopener noreferrer';
    const image = add(link, 'img', '', 'rounded border object-fit-contain');
    image.alt = '查看證據圖片';
    image.width = image.height = 100;
    image.loading = 'lazy';
    image.src = link.href;
  }
}

function reports(status) {
  return async page => {
    const url = admin ? base + 'reports?status=' + status + '&' : '/api/reports/mine?';
    const rows = await api(url + 'page=' + page);
    return () => {
      for (const r of rows) {
        const el = card(labels[r.violationType] + ' · ' + labels[r.status]);
        add(el, 'p', date(r.createdAt) + ' · 案號 ' + r.id, 'text-secondary small');
        add(el, 'p', '關聯交易 ' + (r.orderId || r.productId));
        add(el, 'p', r.description);
        if (!admin) evidenceImages(el, r);
        if (r.result) add(el, 'p', '駁回理由　' + r.result);
        if (admin) button(el, '審核詳情', () => show(detail(r.id)));
      }
      return rows.length;
    };
  };
}

function actions(member) {
  return async page => {
    const data = await api((admin ? base + 'members/' + encode(member) + '/history' : '/api/moderation/me') + '?page=' + page);
    return () => {
      const el = card(admin ? '會員 #' + member + ' 的處分紀錄' :
        '交易狀態 · ' + labels[data.status] + '　累積警告 ' + data.warningCount + ' 次');
      const rows = admin ? data : data.actions;
      for (const a of rows) {
        add(el, 'p', date(a.at || a.createdAt) + '　' + labels[a.action || a.actionType] + '　' + a.reason +
          (admin ? '　管理員 #' + a.adminId + '　案件 ' + a.reportId : ''));
      }
      return rows.length;
    };
  };
}

function controls(el, item, restore) {
  const reason = field(el, '必填理由（會通知當事人，請勿填入私密資料）', 'textarea', 500);
  const group = add(el, 'div', '');
  for (const action of restore ? ['RESTORE'] : ['REJECT', 'WARN', 'SUSPEND']) {
    button(group, labels[action], async () => {
      const body = decision(action, reason.value, item.version);
      if (!confirm('確定執行「' + labels[action] + '」？紀錄將永久保留。')) return;
      const path = restore ? 'members/' + item.id + '/restore' : 'reports/' + encode(item.id) + '/review';
      group.inert = true;
      try {
        await post(base + path, body);
        info('已完成' + labels[action] + '。');
        await show(restore ? suspended : reports('PENDING'));
      } finally { group.inert = false; }
    }, action === 'SUSPEND' ? 'danger' : 'outline-primary');
  }
}

function detail(id) {
  return async () => {
    const r = await api(base + 'reports/' + encode(id));
    const current = r.productId ? await api(base + 'reports/' + encode(id) + '/fulfilment') : null;
    return () => {
      const el = card(labels[r.violationType] + ' · ' + labels[r.status]);
      add(el, 'p', r.id + '　' + date(r.createdAt));
      add(el, 'p', (r.reporterId === 0 ? '系統建案' : '舉報人 #' + r.reporterId) + '　被舉報人 #' + r.reportedMemberId);
      add(el, 'p', '說明　' + r.description);
      add(el, 'p', '證據　' + r.evidenceText, 'bg-light p-3');
      evidenceImages(el, r);
      const s = r.transactionSnapshot;
      add(el, 'h3', (r.orderId ? '訂單 ' : '競標 ') + (r.orderId || r.productId) + ' · 舉報時資料', 'h6');
      if (current) add(el, 'p', '目前履約狀態　' + current.status, 'fw-bold');
      if (r.productId || r.orderId) button(el, '查看商品資訊', () => openProductModal(id));
      add(el, 'p', s.products.join('\n') + '\n狀態 ' + s.status + '　金額 ' + (s.amount ?? '—') +
        (r.orderId ? '　付款 ' + s.payment + '　配送 ' + s.shipment + '　下單時間 ' :
          '　出價次數 ' + s.bidCount + '　最高出價者 #' + s.highestBidderId + '　截止時間 ') + date(s.transactionTime));
      button(el, '查看被舉報人處分紀錄', async () => {
        await show(actions(r.reportedMemberId));
        button(root, '返回案件', () => show(detail(id)));
      });
      if (r.status === 'PENDING') controls(el, r, false);
      else add(el, 'p', date(r.reviewedAt) + '　管理員 #' + r.reviewedBy + '　' + labels[r.decision] + '　' + r.reviewReason);
    };
  };
}

function appendProductRow(parent, label, value) {
  const row = add(parent, 'div', '', 'mb-1 small');
  add(row, 'span', label + '：', 'text-muted');
  add(row, 'span', value, 'fw-medium');
}

function renderRelatedProduct(container, p) {
  const cardEl = add(container, 'article', '', 'border rounded p-3 mb-3 bg-white');
  if (p.deleted) {
    add(cardEl, 'div', '此商品已刪除，以下為保留的歷史資料。', 'alert alert-warning py-2 px-3 small mb-3');
  }
  if (p.image && /^(\/|https?:\/\/)/.test(p.image)) {
    const img = document.createElement('img');
    img.src = p.image;
    img.alt = p.name || '商品圖片';
    img.className = 'img-fluid rounded border mb-3 d-block';
    img.style.maxHeight = '240px';
    img.style.objectFit = 'contain';
    cardEl.append(img);
  }
  const head = add(cardEl, 'div', '', 'd-flex align-items-center flex-wrap gap-2 mb-2');
  add(head, 'h3', p.name || '未命名商品', 'h6 fw-bold mb-0');
  if (p.type) add(head, 'span', productTypeLabels[p.type] || p.type, 'badge bg-primary-subtle text-primary-emphasis');
  if (p.status) {
    const statusBadge = p.deleted ? 'badge bg-secondary' : 'badge bg-info-subtle text-info-emphasis';
    add(head, 'span', productStatusLabels[p.status] || p.status, statusBadge);
  }
  appendProductRow(cardEl, '商品編號', p.id || '—');
  appendProductRow(cardEl, '賣家編號', p.sellerId != null ? '#' + p.sellerId : '—');
  if (p.type === 'auction') {
    if (p.startPrice != null) appendProductRow(cardEl, '起標價', '$' + p.startPrice);
    if (p.currentPrice != null) appendProductRow(cardEl, '目前最高價', '$' + p.currentPrice);
    if (p.bidIncrement != null) appendProductRow(cardEl, '加價幅度', '$' + p.bidIncrement);
    if (p.bidCount != null) appendProductRow(cardEl, '出價次數', String(p.bidCount));
    if (p.highestBidderId != null) appendProductRow(cardEl, '最高出價者', '#' + p.highestBidderId);
    if (p.endTime) appendProductRow(cardEl, '截止時間', date(p.endTime));
  } else if (p.price != null || p.quantity != null) {
    if (p.price != null) appendProductRow(cardEl, '商品售價', '$' + p.price);
    if (p.quantity != null) appendProductRow(cardEl, '目前庫存', String(p.quantity));
  }
  if (p.orderUnitPrice != null || p.orderQuantity != null) {
    appendProductRow(cardEl, '訂單單價', p.orderUnitPrice != null ? '$' + p.orderUnitPrice : '—');
    appendProductRow(cardEl, '購買數量', p.orderQuantity != null ? String(p.orderQuantity) : '—');
    if (p.orderVariant) appendProductRow(cardEl, '商品規格', p.orderVariant);
  }
  if (p.tags?.length) appendProductRow(cardEl, '標籤', p.tags.join('、'));
  if (p.shipping?.length) {
    appendProductRow(cardEl, '配送方式', p.shipping.map(s => shippingLabels[s] || s).join('、'));
  }
  if (p.desc) {
    add(cardEl, 'div', '商品說明：', 'text-muted small mt-2 mb-1');
    const desc = add(cardEl, 'p', p.desc, 'small bg-light p-2 rounded mb-0');
    desc.style.whiteSpace = 'pre-wrap';
  }
}

async function openProductModal(reportId) {
  const modalEl = document.getElementById('reportProductModal');
  const body = document.getElementById('report-product-modal-body');
  if (!modalEl || !body) return;
  body.textContent = '載入中…';
  window.bootstrap?.Modal.getOrCreateInstance(modalEl).show();
  try {
    const items = await api(base + 'reports/' + encode(reportId) + '/products');
    body.replaceChildren();
    if (!items.length) {
      add(body, 'p', '查無此案件的關聯商品資訊。', 'text-muted mb-0');
      return;
    }
    items.forEach(p => renderRelatedProduct(body, p));
  } catch (e) {
    body.replaceChildren();
    add(body, 'div', e.message || '無法取得商品資訊。', 'alert alert-danger mb-0');
  }
}

async function suspended(page) {
  const rows = await api(base + 'suspensions?page=' + page);
  return () => {
    for (const s of rows) {
      const el = card('會員 #' + s.id + ' · 已停權');
      add(el, 'p', date(s.suspendedAt) + '　' + s.reason);
      button(el, '處分紀錄', () => show(actions(s.id)));
      controls(el, s, true);
    }
    return rows.length;
  };
}

async function heldAuctions() {
  const rows = await api(base + 'auction-holds');
  return () => {
    for (const h of rows) {
      const el = card(h.name + ' · 競標暫停');
      add(el, 'p', '商品 ' + h.id + '　賣家 #' + h.seller + '　最高出價者 #' + h.bidder +
        '　金額 ' + h.price + '　原截止時間 ' + date(h.endTime));
      button(el, '查看出價者處分紀錄', () => show(actions(h.bidder)));
      const reason = field(el, '人工審核理由', 'textarea', 500);
      button(el, '確認取消此場競標', async () => {
        if (!reason.value.trim()) throw new Error('請填寫理由');
        if (!confirm('取消後不會自動產生得標者，賣家須重新刊登。')) return;
        await post(base + 'auction-holds/' + encode(h.id) + '/cancel', {reason:reason.value.trim()});
        info('已取消並通知競標雙方。');
        await show(heldAuctions);
      }, 'danger');
    }
    return rows.length;
  };
}

async function start() {
  const { user } = await api('/api/auth/me');
  if (admin !== (user.role === 'ADMIN')) {
    root.textContent = '此帳號無法使用本頁。';
    return;
  }
  if (admin) {
    for (const status of ['PENDING', 'CONFIRMED', 'REJECTED'])
      button(tabs, labels[status], () => show(reports(status)));
    button(tabs, '暫停競標', () => show(heldAuctions));
    button(tabs, '停權與復權', () => show(suspended));
    button(tabs, '查詢會員紀錄', () => {
      const id = prompt('請輸入會員編號');
      if (id && /^\d+$/.test(id)) return show(actions(id));
    });
    await show(params.has('case') ? detail(params.get('case')) : reports('PENDING'));
  } else {
    button(tabs, '我的舉報', () => show(reports()));
    button(tabs, '交易與處分紀錄', () => show(actions()));
    button(tabs, '新增舉報', newReport, 'primary');
    if (params.has('productId') || params.has('orderId')) newReport();
    else await show(actions());
  }
}
start().catch(e => { root.textContent = ''; failure(e); });
