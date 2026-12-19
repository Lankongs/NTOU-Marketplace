import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

test('registration sends to the selected mailbox and preserves leading zeroes', async () => {
  const controls = {};
  for (const name of ['registerForm', 'password', 'confirmPassword', 'submit', 'error', 'sendCode', 'codeHint']) {
    controls['#' + name] = {
      addEventListener(event, listener) { this[event] = listener; },
      classList: { add() {}, remove() {} }
    };
  }
  const form = controls['#registerForm'];
  const email = { value: 'A@MAIL.NTOU.EDU.TW', reportValidity: () => true,
    addEventListener(event, listener) { this[event] = listener; } };
  const code = { value: '', focus() {} };
  form.elements = { email, code, account: { value: 'student' }, displayName: { value: 'Student' } };
  form.reset = () => {};
  const calls = [];
  let now = 100000;
  let tick;
  const context = vm.createContext({
    document: { querySelector: key => controls[key] },
    Date: { now: () => now },
    setTimeout(fn) { tick = fn; }, clearTimeout() {}, location: { replace() {} }
  });
  const api = new vm.SyntheticModule(['api', 'post'], function () {
    this.setExport('api', async () => ({}));
    this.setExport('post', async (path, body) => {
      if (body.email === 'wait@mail.ntou.edu.tw') {
        throw Object.assign(new Error('wait'), { status: 429, retryAfterMs: 22500 });
      }
      calls.push({ path, body });
      return { message: 'sent' };
    });
  }, { context });
  const script = new vm.SourceTextModule(
    readFileSync(new URL('../javascripts/auth/register.js', import.meta.url), 'utf8'), { context });
  await script.link(() => api);
  await script.evaluate();
  const send = controls['#sendCode'];
  await send.click();
  assert.equal(calls[0].path, '/api/auth/registration-code');
  assert.equal(calls[0].body.email, 'a@mail.ntou.edu.tw');
  assert.equal(send.disabled, true);
  email.value = 'wait@mail.ntou.edu.tw';
  email.input();
  await send.click();
  const hint = controls['#codeHint'];
  assert.equal(hint.textContent, '請再等 23 秒後重寄。');
  assert.equal(send.textContent, '23 秒後重寄');
  now += 1000;
  tick();
  assert.equal(hint.textContent, '請再等 22 秒後重寄。');
  assert.equal(send.disabled, true);
  now += 21500;
  tick();
  assert.equal(send.disabled, false);
  assert.equal(hint.textContent, '現在可以重新寄送驗證碼。');
  code.value = '000123';
  email.value = 'b@mail.ntou.edu.tw';
  email.input();
  assert.equal(code.value, '');
  assert.equal(send.disabled, false);
  await send.click();
  code.value = '012345';
  await form.submit({ preventDefault() {} });
  assert.equal(calls[2].path, '/api/auth/register');
  assert.equal(calls[2].body.email, email.value);
  assert.equal(calls[2].body.code, '012345');
});
