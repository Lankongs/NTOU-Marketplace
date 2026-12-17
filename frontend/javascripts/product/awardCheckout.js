import { deliverySummary } from '../mainArea/deliverySummary.js';
import { api, post } from '../auth/api.js';
import { methods, fields, labels, request } from './awardFields.mjs';

function add(parent, tag, text, style = '') {
  const el = document.createElement(tag);
  el.className = style;
  el.textContent = text;
  parent.append(el);
  return el;
}

export async function renderAward(section, product) {
  if (!section) return;
  section.querySelector('[data-award]')?.remove();
  if (product.status !== 'sold' || !product.isHighestBidder) return;
  const box = add(section, 'div', '正在查詢得標資料…', 'border rounded p-3 mt-3');
  box.dataset.award = product.id;
  const path = '/api/auction-awards/' + encodeURIComponent(product.id);
  function done(id) {
    box.textContent = '已建立訂單 ' + id + '　';
    add(box, 'a', '查看我的訂單').href = './selfPage.html?view=purchase';
  }
  try {
    const quote = await api(path);
    if (quote.orderId) return done(quote.orderId);
    const codes = Object.keys(quote.fees).filter(code => Object.hasOwn(methods, code));
    if (!codes.length) {
      box.textContent = '賣家尚未設定可用運費，請聯繫賣家。';
      return;
    }
    box.replaceChildren();
    add(box, 'h3', '得標履約 · NT$ ' + quote.price, 'h5');
    add(box, 'p', '請於得標後 72 小時內下單。逾時將送交管理員確認。', 'text-secondary small');
    const method = add(box, 'select', '', 'form-select');
    method.setAttribute('aria-label', '配送方式');
    for (const code of codes) add(method, 'option', methods[code] + ' · 運費 NT$ ' + quote.fees[code]).value = code;
    const inputs = add(box, 'div', '');
    const message = add(box, 'p', '', 'text-danger');
    message.setAttribute('role','alert');
    const submit = add(box, 'button', '', 'btn btn-primary');
    submit.type = 'button';
    method.onchange = () => {
      inputs.replaceChildren();
      for (const key of fields[method.value]) {
        const label = add(inputs, 'label', labels[key], 'd-block my-2');
        const field = add(label, 'input', '', 'form-control');
        field.type = key === 'meetingTime' ? 'datetime-local' : 'text';
        field.name = key;
        field.maxLength = 200;
      }
      submit.textContent = '確認下單 · 共 NT$ ' + (quote.price + quote.fees[method.value]);
    };
    method.onchange();
    submit.onclick = async () => {
      submit.disabled = true;
      try {
        const values = Object.fromEntries([...inputs.querySelectorAll('input')].map(i => [i.name, i.value]));
        const body = request(quote, method.value, values);
        const total = body.confirmedUnitPrice + body.confirmedShippingFee;
        if (!window.confirm(['請確認得標訂單', ...deliverySummary(body),
          '運費：NT$ ' + body.confirmedShippingFee, '應付總額：NT$ ' + total].join('\n'))) {
          submit.disabled = false;
          return;
        }
        const order = await post(path + '/orders', body);
        done(order.id);
      } catch (error) {
        message.textContent = error.status === 409 ? '請重新整理確認訂單或費用。' : error.message;
        submit.disabled = false;
      }
    };
  } catch {
    box.textContent = '無法取得正式得標紀錄，請重新整理或聯絡管理員。';
  }
}
