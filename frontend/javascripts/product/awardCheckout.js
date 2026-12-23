import { api } from '../auth/api.js';

export async function renderAward(section, product) {
  if (!section) return;
  section.querySelector('[data-award]')?.remove();
  if (product.status !== 'sold' || !product.isHighestBidder || !product.auctionOrdered) return;

  const notice = document.createElement('p');
  notice.dataset.award = product.id;
  notice.className = 'text-secondary small mt-3';
  section.append(notice);
  notice.textContent = '得標訂單已成立。';
  const link = document.createElement('a');
  link.href = './selfPage.html?view=purchase';
  link.textContent = '查看我的訂單';
  notice.append(link);
  try {
    const quote = await api('/api/auction-awards/' + encodeURIComponent(product.id));
    if (quote.orderId) {
      link.href += '&orderId=' + encodeURIComponent(quote.orderId);
      link.textContent = '查看訂單';
    }
  } catch {
    // 若舊商品無法取得得標紀錄，仍可從購買清單查看訂單。
  }
}
