import { api, post } from './auth/api.js';

function setupAdminTopBar() {
  const userButton = document.getElementById('user-button');
  const memberLabel = document.getElementById('member-label');
  const settingButton = document.getElementById('setting-button');
  const logoutButton = document.getElementById('logout-button');
  const authMessage = document.getElementById('auth-message');
  if (!userButton || !memberLabel) return;

  let loggedIn = false;

  async function refreshAdminMember() {
    try {
      const { user } = await api('/api/auth/me');
      if (user?.account) {
        const account = document.createElement('span');
        const nickname = document.createElement('span');
        account.textContent = account.title = `帳號　${user.account}`;
        nickname.textContent = nickname.title = `暱稱　${user.displayName || user.account}`;
        memberLabel.replaceChildren(account, nickname);
        userButton.setAttribute('aria-label', `${account.title}，${nickname.title}，會員選單`);
        userButton.dataset.bsToggle = 'dropdown';
        userButton.classList.add('dropdown-toggle');
        if (logoutButton) logoutButton.hidden = false;
        if (authMessage) authMessage.hidden = true;
        loggedIn = true;
      }
    } catch (error) {
      loggedIn = false;
      window.bootstrap?.Dropdown.getInstance(userButton)?.hide();
      delete userButton.dataset.bsToggle;
      userButton.classList.remove('dropdown-toggle');
      if (logoutButton) logoutButton.hidden = true;
      if (error.status === 401) {
        window.location.replace('./login.html');
        return;
      }
      memberLabel.textContent = '登入';
      userButton.setAttribute('aria-label', '會員登入');
      if (authMessage) {
        authMessage.textContent = '無法取得登入狀態，請確認後端連線。';
        authMessage.hidden = false;
      }
    }
  }

  userButton.addEventListener('click', () => {
    if (!loggedIn) window.location.assign('./login.html');
  });

  settingButton?.addEventListener('click', () => {
    // 沿用 initTop.js 與 adminDemo.js 既有行為（尚未串接設定頁）
  });

  logoutButton?.addEventListener('click', async () => {
    logoutButton.disabled = true;
    try {
      await post('/api/auth/logout');
      window.location.replace('./login.html');
    } catch (error) {
      if (authMessage) {
        authMessage.textContent = error.message || '登出失敗';
        authMessage.hidden = false;
      }
      logoutButton.disabled = false;
    }
  });

  refreshAdminMember();
  window.addEventListener('pageshow', (event) => {
    if (event.persisted) refreshAdminMember();
  });
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', setupAdminTopBar);
} else {
  setupAdminTopBar();
}
