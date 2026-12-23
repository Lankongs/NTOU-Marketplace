import { api, post } from './api.js';

api('/api/auth/me').then(({ user }) => {
  if (user?.role === 'ADMIN') location.replace('/admin.html');
}).catch(() => {});

const form = document.querySelector('#registerForm');
const password = document.querySelector('#password');
const confirmation = document.querySelector('#confirmPassword');
const submit = document.querySelector('#submit');
const error = document.querySelector('#error');
const email = form.elements.email;
const code = form.elements.code;
const send = document.querySelector('#sendCode');
const hint = document.querySelector('#codeHint');
const cooldowns = new Map();
let sending = false;
let timer;
let showWait = false;

function refreshButton() {
  clearTimeout(timer);
  const until = cooldowns.get(email.value.trim().toLowerCase()) || 0;
  const remaining = until - Date.now();
  const seconds = Math.ceil(remaining / 1000);
  send.disabled = sending || submit.disabled || seconds > 0;
  send.textContent = sending ? '寄送中…' : seconds > 0 ? seconds + ' 秒後重寄' : until ? '重新寄送' : '寄送驗證碼';
  if (showWait) {
    hint.textContent = seconds > 0 ? '請再等 ' + seconds + ' 秒後重寄。' : '現在可以重新寄送驗證碼。';
    if (seconds <= 0) {
      showWait = false;
      hint.classList.remove('failed');
    }
  }
  if (seconds > 0) timer = setTimeout(refreshButton, (remaining - 1) % 1000 + 1);
}

email.addEventListener('input', () => {
  showWait = false;
  code.value = '';
  hint.textContent = '驗證碼 5 分鐘內有效。';
  hint.classList.remove('failed');
  refreshButton();
});

send.addEventListener('click', async () => {
  if (send.disabled || !email.reportValidity()) return;
  const address = email.value.trim().toLowerCase();
  sending = email.readOnly = submit.disabled = true;
  error.hidden = true;
  refreshButton();
  try {
    const result = await post('/api/auth/registration-code', { email: address });
    cooldowns.set(address, Date.now() + Number(result.retryAfterMs ?? 60000));
    hint.classList.remove('failed');
    hint.textContent = result.message + ' 沒收到信請查看垃圾郵件。';
    code.value = '';
    code.focus();
  } catch (failure) {
    if (failure.status === 429 && failure.retryAfterMs > 0) {
      cooldowns.set(address, Date.now() + failure.retryAfterMs);
      showWait = true;
    }
    hint.classList.add('failed');
    hint.textContent = failure.status ? failure.message : '寄送失敗，請確認網路連線後重試。';
  } finally {
    sending = email.readOnly = submit.disabled = false;
    refreshButton();
  }
});

form.addEventListener('submit', async event => {
  event.preventDefault();
  if (submit.disabled) return;
  error.hidden = true;

  if (password.value !== confirmation.value) {
    error.textContent = '兩次輸入的密碼不一致。';
    error.hidden = false;
    confirmation.focus();
    return;
  }

  submit.disabled = true;
  refreshButton();
  submit.textContent = '註冊中…';
  try {
    await post('/api/auth/register', {
      account: form.elements.account.value.trim(),
      displayName: form.elements.displayName.value.trim(),
      password: password.value,
      email: email.value.trim(),
      code: code.value
    });
    form.reset();
    try {
      sessionStorage.setItem('ntou_registration_success', '1');
    } catch {
      // Account creation already succeeded, so continue to login.
    }
    location.replace('/login.html');
  } catch (failure) {
    error.textContent = '註冊服務暫時無法使用，請稍後再試。';
    if (failure.status >= 400 && failure.status < 500) {
      error.textContent = failure.message;
    }
    error.hidden = false;
    submit.disabled = false;
    refreshButton();
    submit.textContent = '註冊';
  }
});
