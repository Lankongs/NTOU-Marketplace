// 回傳純文字，插入 HTML 前由結帳頁統一跳脫。
export function deliverySummary({shippingCode, shippingInfo: f}) {
    switch (shippingCode) {
        case 'seven':
        case 'family': {
            const brand = shippingCode === 'seven' ? '7-ELEVEN' : '全家';
            const name = f.storeName.trim();
            const hasBrand = shippingCode === 'seven' ? /^7[- ]?(?:eleven|11)/i.test(name) : name.startsWith(brand);
            const full = hasBrand ? name : brand + ' ' + name;
            return [(full.endsWith('門市') || full.endsWith('店')) ? full : full + '門市'];
        }
        case 'post':
            return ['郵寄', '收件人：' + f.recipientName, '聯絡電話：' + f.phone,
                '收件地址：' + f.postalCode + ' ' + f.address];
        case 'meet':
            return ['校內面交', '面交地點：' + f.meetingPlace,
                '面交時間：' + f.meetingTime.replace('T',' ')];
        default: throw new Error('請確認配送方式');
    }
}
