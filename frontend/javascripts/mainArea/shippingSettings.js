
import { api } from "../auth/api.js";
import { requestWithCsrf } from "../product/productApi.js";

const SHIPPING_API = "/api/shipping-settings/me";

const SHIPPING_METHODS = [
    "seven",
    "family",
    "post"
];

// ==========================================
// 初始化賣家運費設定
// ==========================================
export function initShippingSettings() {

    const form = document.getElementById(
        "shipping-settings-form"
    );

    const notice = document.getElementById(
        "shipping-settings-notice"
    );

    if (!form || !notice) return;

    const submitButton = form.querySelector(
        'button[type="submit"]'
    );

    let currentFees = {};
    const hint = document.querySelector('#shipping-settings-form .small.text-muted');
    if (hint) hint.textContent = '預設運費：面交 0 元、超商 36 元、郵寄 90 元。面交固定免運，其餘可自行修改。';
    for (const [code, amount] of Object.entries({seven:36, family:36, post:90})) {
        const field = document.getElementById('shipping-fee-' + code);
        if (field) field.placeholder = '預設 ' + amount + ' 元';
    }

    // ======================================
    // 顯示操作結果
    // ======================================
    function showNotice(message, success) {

        notice.className = success
            ? "alert alert-success"
            : "alert alert-danger";

        notice.textContent = message;
        notice.hidden = false;
    }

    // ======================================
    // 讀取 MongoDB 中的運費設定
    // ======================================
    async function loadShippingFees() {

        submitButton.disabled = true;

        try {

            const fees = await api(SHIPPING_API, {
                cache: "no-store"
            });

            currentFees = fees;

            for (const method of SHIPPING_METHODS) {

                const input = document.getElementById(
                    `shipping-fee-${method}`
                );

                if (!input) continue;

                const value = fees[method];

                input.value =
                    Number.isSafeInteger(value) && value >= 0
                        ? String(value)
                        : "";
            }

        } catch (error) {

            console.error(
                "讀取賣家運費失敗：",
                error
            );

            showNotice(
                error.message || "無法讀取運費設定",
                false
            );

            return;

        }

        submitButton.disabled = false;
    }

    // ======================================
    // 儲存運費至 MongoDB
    // ======================================
    form.addEventListener("submit", async (event) => {

        event.preventDefault();

        if (!form.reportValidity()) return;
        if (submitButton.disabled) return;

        // 保留既有資料，校內面交固定為 0 元
        const fees = {
            ...currentFees,
            meet: 0
        };

        // 讀取 7-ELEVEN、全家、郵寄運費
        for (const method of SHIPPING_METHODS) {

            const input = document.getElementById(
                `shipping-fee-${method}`
            );

            if (!input) {
                showNotice("找不到運費輸入欄位", false);
                return;
            }

            const amount = Number(input.value);

            if (
                !input.value.trim() ||
                !Number.isSafeInteger(amount) ||
                amount < 0
            ) {

                showNotice(
                    "運費必須是 0 以上的整數",
                    false
                );

                input.focus();
                return;
            }

            fees[method] = amount;
        }

        submitButton.disabled = true;

        try {

            // 呼叫 PUT API，並帶上 CSRF Token
            const savedFees = await requestWithCsrf(
                SHIPPING_API,
                {
                    method: "PUT",
                    body: fees
                }
            );

            currentFees = savedFees;

            showNotice(
                "運費設定已成功儲存至資料庫！",
                true
            );

        } catch (error) {

            console.error(
                "儲存運費設定失敗：",
                error
            );

            showNotice(
                error.message || "運費儲存失敗",
                false
            );

        } finally {

            submitButton.disabled = false;
        }
    });

    // 進入頁面時載入後端運費資料
    loadShippingFees();
}
