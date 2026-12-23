// 只有後端負責修改訂單狀態，瀏覽器僅顯示期限。
export function canNotifyArrival(o) {
    return o.source === 'backend' && o.status === 'processing' &&
        ['seven', 'family', 'post'].includes(o.shippingCode) &&
        o.paymentStatus === 'paid' && o.shipmentStatus === 'shipped' &&
        o.inventoryAdjusted === true && o.inventoryRestored === false &&
        Boolean(o.trackingNumber?.trim()) &&
        [null,undefined,'none','rejected'].includes(o.cancelStatus) &&
        !o.arrivalNotifiedAt && !o.autoCompleteAt && !o.receiptPausedAt && !o.receiptBlocked;
}

export function remaining(deadline, now = Date.now()) {
    const minutes = Math.ceil((deadline - now) / 60000);
    if (minutes <= 0) return '期限已到，等待系統確認';
    return `剩餘 ${Math.floor(minutes / 1440)} 天 ${Math.floor(minutes / 60) % 24} 小時 ${minutes % 60} 分`;
}

export function receiptNotice(o) {
    if (o.status === 'completed' && o.completedAutomatically) return '<p>此筆訂單已由系統自動完成。</p>';
    if (o.status !== 'processing' || o.shipmentStatus !== 'shipped' || o.shippingCode === 'meet') return '';
    if (o.receiptBlocked) return '<p class="alert alert-warning">舉報成立，已停止自動完成。請依案件結果處理。</p>';
    if (o.receiptPausedAt) return '<p class="alert alert-warning">訂單舉報審核中，已暫停自動完成。</p>';
    const deadline = Date.parse(o.autoCompleteAt);
    if (!Number.isFinite(deadline)) return '';
    const date = new Date(deadline).toLocaleString('zh-TW', { timeZone:'Asia/Taipei',hour12:false });
    return `<div class="alert alert-info small">賣家已通知到貨。預計於 ${date}（台灣時間）自動完成。
        <strong class="d-block" data-receipt-deadline="${deadline}">${remaining(deadline)}</strong>
        如有異議，請在期限前點選本頁舉報按鈕並送出案件，系統將暫停自動完成。</div>`;
}

if (typeof document !== 'undefined' && typeof window !== 'undefined' && document.getElementById('sales-order-list')) {
    window.setInterval(() => {
        document.querySelectorAll('[data-receipt-deadline]').forEach(el => {
            el.textContent = remaining(Number(el.dataset.receiptDeadline));
        });
    }, 30000);
}
