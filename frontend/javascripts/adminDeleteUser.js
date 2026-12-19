import { api, post } from './auth/api.js';

const DEV_USERS_API = '/api/admin/dev-tools/users';

function createEl(tag, className, text) {
  const el = document.createElement(tag);
  if (className) el.className = className;
  if (text !== undefined) el.textContent = text;
  return el;
}

function initAdminDeleteUser() {
  const openBtn = document.getElementById('open-delete-user-modal-btn');
  const modalEl = document.getElementById('deleteUserModal');
  const statusEl = document.getElementById('delete-user-status');
  const searchForm = document.getElementById('delete-user-search-form');
  const searchInput = document.getElementById('delete-user-search-input');
  const listEl = document.getElementById('delete-user-list');
  if (!openBtn || !modalEl || !statusEl || !searchForm || !searchInput || !listEl) return;

  function showStatus(message, isDanger = false) {
    statusEl.className = `alert ${isDanger ? 'alert-danger' : 'alert-success'} small py-2 mb-3`;
    statusEl.textContent = message;
    statusEl.hidden = false;
  }

  function renderMembers(members) {
    listEl.replaceChildren();
    if (!members.length) {
      listEl.append(createEl('p', 'text-muted small mb-0', '沒有符合條件的非管理員使用者。'));
      return;
    }

    members.forEach((member) => {
      const card = createEl('div', 'border rounded p-3 bg-white d-flex justify-content-between align-items-center flex-wrap gap-2');
      const info = createEl('div', 'small');

      const header = createEl('div', 'd-flex align-items-center flex-wrap gap-2 mb-1');
      header.append(
        createEl('span', 'fw-bold', `#${member.id} ${member.account}`),
        createEl('span', 'text-dark', member.displayName || '—'),
        createEl(
          'span',
          member.tradingStatus === 'SUSPENDED'
            ? 'badge bg-danger-subtle text-danger-emphasis'
            : 'badge bg-secondary-subtle text-secondary-emphasis',
          member.tradingStatus === 'SUSPENDED' ? '已停權' : '正常'
        )
      );

      const email = createEl('div', 'text-muted', member.schoolEmail || '未填寫學校信箱');
      info.append(header, email);

      const delBtn = createEl('button', 'btn btn-danger btn-sm', '刪除使用者');
      delBtn.type = 'button';
      delBtn.addEventListener('click', () => handleDelete(member, delBtn));

      card.append(info, delBtn);
      listEl.append(card);
    });
  }

  async function loadMembers(query = '') {
    listEl.textContent = '載入中…';
    try {
      const suffix = query.trim() ? `?q=${encodeURIComponent(query.trim())}` : '';
      const members = await api(`${DEV_USERS_API}${suffix}`);
      renderMembers(members);
      return true;
    } catch (error) {
      listEl.replaceChildren();
      listEl.append(createEl('div', 'alert alert-danger small mb-0', error.message || '無法載入使用者列表。'));
      return false;
    }
  }

  async function handleDelete(member, button) {
    const confirmed = window.confirm(
      `確定永久刪除使用者 #${member.id}（${member.account}）？\n將一併刪除使用者資料、交易資訊、通知、商品與運費設定，且無法復原。`
    );
    if (!confirmed) return;

    button.disabled = true;
    button.textContent = '刪除中…';
    try {
      const summary = await post(`${DEV_USERS_API}/${encodeURIComponent(member.id)}/delete`);
      const counts = summary.deletedCounts || {};
      const highlights = [
        `商品 ${counts.products ?? 0}`,
        `訂單 ${counts.orders ?? 0}`,
        `通知 ${counts.notifications ?? 0}`,
        `訊息 ${counts.messages ?? 0}`,
        `運費設定 ${counts.seller_shipping_settings ?? 0}`,
      ].join('、');
      showStatus(`已刪除使用者 #${summary.memberId}（${summary.account}），清除摘要：${highlights}。`);
      await loadMembers(searchInput.value);
    } catch (error) {
      showStatus(error.message || '刪除使用者失敗。', true);
      button.disabled = false;
      button.textContent = '刪除使用者';
    }
  }

  api(DEV_USERS_API)
    .then(() => {
      openBtn.hidden = false;
    })
    .catch(() => {
      openBtn.hidden = true;
    });

  openBtn.addEventListener('click', () => {
    statusEl.hidden = true;
    window.bootstrap?.Modal.getOrCreateInstance(modalEl).show();
    loadMembers(searchInput.value);
  });

  searchForm.addEventListener('submit', (event) => {
    event.preventDefault();
    statusEl.hidden = true;
    loadMembers(searchInput.value);
  });
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', initAdminDeleteUser);
} else {
  initAdminDeleteUser();
}
