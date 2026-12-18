import { api, post } from './api.js';
import { setMessageUnreadMember } from '../message/messageUnread.js';

function setupMember() {
  const button = document.querySelector('#user-button');
  if (!button) return;
  const label = document.querySelector('#member-label');
  const logout = document.querySelector('#logout-button');
  const message = document.querySelector('#auth-message');
  let loggedIn = false;
  let revision = 0;
  async function refreshMember() {
    const version = ++revision;
    const admin = document.getElementById('admin-entry');
    admin?.remove();
    try {
      const { user } = await api('/api/auth/me', { cache: 'no-store' });
      if (version !== revision) return;
      const account = document.createElement('span');
      const nickname = document.createElement('span');
      account.textContent = account.title = '帳號　' + user.account;
      nickname.textContent = nickname.title = '暱稱　' + (user.displayName || user.account);
      label.replaceChildren(account, nickname);
      button.setAttribute('aria-label', account.title + '，' + nickname.title + '，會員選單');
      button.dataset.bsToggle = 'dropdown';
      button.classList.add('dropdown-toggle');
      logout.hidden = false;
      message.hidden = true;
      loggedIn = true;
      setMessageUnreadMember(user.id);
      if (user.role === 'ADMIN') {
        const li = document.createElement('div');
        li.id = 'admin-entry';
        const link = document.createElement('a');
        link.className = 'btn btn-sm';
        link.href = './admin.html';
        link.textContent = '案件管理';
        li.append(link);
        document.querySelector('.market-actions').append(li);
      }
    } catch (error) {
      if (version !== revision) return;
      if (error.status === 401) setMessageUnreadMember(null);
      loggedIn = false;
      window.bootstrap?.Dropdown.getInstance(button)?.hide();
      delete button.dataset.bsToggle;
      button.classList.remove('dropdown-toggle');
      label.textContent = '登入';
      logout.hidden = true;
      button.setAttribute('aria-label', '會員登入');
      message.hidden = error.status === 401;
      if (!message.hidden) message.textContent = '無法取得登入狀態，請確認後端連線。';
    }
  }
  button.addEventListener('click', () => { if (!loggedIn) location.assign('./login.html'); });
  logout.addEventListener('click', async () => {
    logout.disabled = true;
    try {
      await post('/api/auth/logout');
      setMessageUnreadMember(null);
      location.replace('./login.html');
    }
    catch (error) { message.textContent = error.message; message.hidden = false; logout.disabled = false; }
  });
  refreshMember();
  // 舊的會員查詢不能在快取返回後更新登入狀態。
  window.addEventListener('pagehide', () => {
    revision++;
    loggedIn = false;
    label.textContent = '登入';
    logout.hidden = true;
    delete button.dataset.bsToggle;
    button.classList.remove('dropdown-toggle');
    document.getElementById('admin-entry')?.remove();
  });
  window.addEventListener('pageshow', event => { if (event.persisted) refreshMember(); });
}
if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', setupMember);
else setupMember();
