
package com.NTOUMarketplace.backend.order;

import java.util.List;

public final class OrderShippingMethods {

    private OrderShippingMethods() {
    }

    // 判斷商品是否支援買家選擇的配送方式
    public static boolean supports(
            List<String> shipping,
            String shippingCode) {

        if (shipping == null || shippingCode == null) {
            return false;
        }

        for (String raw : shipping) {

            if (raw == null) {
                continue;
            }

            String method = raw.trim();

            // 已經是標準代碼
            if (method.equals(shippingCode)) {
                return true;
            }

            // 相容既有商品資料中的中文名稱
            boolean matched = switch (shippingCode) {

                case "meet" ->
                        method.equals("校內面交");

                case "seven" ->
                        method.equals("7-ELEVEN 取貨") ||
                        isBothStores(method);

                case "family" ->
                        method.equals("全家取貨") ||
                        isBothStores(method);

                case "post" ->
                        method.equals("郵寄") ||
                        method.equals("郵寄包裹");

                default -> false;
            };

            if (matched) {
                return true;
            }
        }

        return false;
    }

    // 同時支援 7-ELEVEN 和全家的超商取貨選項
    private static boolean isBothStores(String method) {

        return method.equals("超商取貨") ||
                method.equals("超商取貨 (7-11 / 全家)") ||
                method.equals("超商取貨（7-11／全家）") ||
                method.equals("超商取貨（7-11 / 全家）");
    }
}
