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
  const context = vm.createContext({
    document: { querySelector: key => controls[key] },
    setTimeout() {}, clearTimeout() {}, location: { replace() {} }
  });
  const api = new vm.SyntheticModule(['api', 'post'], function () {
    this.setExport('api', async () => ({}));
    this.setExport('post', async (path, body) => { calls.push({ path, body }); return { message: 'sent' }; });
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
