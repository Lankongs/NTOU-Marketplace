const base = "/api/messages";

// 入口只提供商品或訂單編號，由後端確認對話對象。
export function chatContext(type, id, signal) {
  return request(base + "/context/" + type + "/" + encodeURIComponent(id), { signal });
}

async function request(path, options = {}) {
  const controller = new AbortController();
  const cancel = () => controller.abort();
  const timer = setTimeout(() => controller.abort(new DOMException("請求逾時", "TimeoutError")), 10000);
  try {
    options.signal?.throwIfAborted();
    options.signal?.addEventListener("abort", cancel, { once: true });
    const response = await fetch(path, {
      credentials: "same-origin", cache: "no-store", ...options, signal: controller.signal
    });
    if (response.status === 204) return null;
    if (!response.ok) {
      const body = await response.json().catch(() => null);
      controller.signal.throwIfAborted();
      const error = new Error(response.status === 413 ? "圖片不可超過 5 MB，整份訊息最多 6 MB。"
        : body?.message || "聊天室請求失敗，請稍後再試。");
      error.status = response.status;
      throw error;
    }
    // 收到標頭後仍可能卡在讀取本文，解析完成才解除逾時。
    return await response.json();
  } catch (error) {
    controller.signal.throwIfAborted();
    throw error;
  } finally {
    clearTimeout(timer);
    options.signal?.removeEventListener("abort", cancel);
  }
}

// Session 變更時重新取得 CSRF，重試仍沿用同一份訊息。
async function write(path, method, data, canWrite = () => true) {
  // FormData 由瀏覽器產生 boundary，重試沿用原圖與傳送識別碼。
  const body = data.image ? new FormData() : JSON.stringify(data);
  if (data.image) {
    for (const [name, value] of Object.entries(data)) {
      if (value === null || value === undefined) continue;
      body.append(name, value);
    }
  }
  for (let attempt = 0; attempt < 2; attempt++) {
    if (!canWrite()) throw new DOMException("登入狀態待確認", "AbortError");
    const csrf = await request("/api/auth/csrf");
    // 離開頁面後不可使用新 Session 的 CSRF 重送原帳號的請求。
    if (!canWrite()) throw new DOMException("登入狀態待確認", "AbortError");
    try {
      return await request(path, {
        method, body,
        headers: { ...(data.image ? {} : { "Content-Type": "application/json" }), [csrf.headerName]: csrf.token }
      });
    } catch (error) {
      if (error.status !== 403 || attempt) throw error;
    }
  }
}

export const currentMember = async () => (await request("/api/auth/me")).user;

export function conversations(cursor, signal) {
  return request(base + "/conversations" + (cursor ? "?" + new URLSearchParams({ cursor }) : ""), { signal });
}

export function historyPage(peerId, { before, after, signal } = {}) {
  const query = before ? { before } : after ? { after } : null;
  return request(base + "/with/" + peerId + (query ? "?" + new URLSearchParams(query) : ""), { signal });
}

export function unread(peerId, signal) {
  return request(base + "/unread" + (peerId ? "?" + new URLSearchParams({ peerId }) : ""), { signal });
}

export function sendMessage(peerId, data, canWrite) {
  return write(base + "/with/" + peerId, "POST", data, canWrite);
}

export function markRead(peerId, messageIds, canWrite) {
  return write(base + "/with/" + peerId + "/read", "PATCH", { messageIds }, canWrite);
}
