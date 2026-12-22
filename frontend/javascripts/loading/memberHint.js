const MEMBER_HINT_KEY = "ntou_member_hint_v1";

/**
 * 讀取非敏感會員顯示摘要（僅帳號與暱稱，供切頁預先顯示）。
 */
export function readMemberHint(storage = globalThis.sessionStorage) {
  if (!storage) return null;
  try {
    const raw = storage.getItem(MEMBER_HINT_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed.account !== "string" || !parsed.account.trim()) {
      return null;
    }
    const account = parsed.account.trim();
    const displayName =
      typeof parsed.displayName === "string" && parsed.displayName.trim()
        ? parsed.displayName.trim()
        : account;
    return { account, displayName };
  } catch {
    return null;
  }
}

/**
 * 寫入非敏感會員顯示摘要；管理員或不完整資料不快取並清除舊值。
 */
export function writeMemberHint(user, storage = globalThis.sessionStorage) {
  if (!storage) return;
  if (!user || user.role === "ADMIN" || typeof user.account !== "string" || !user.account.trim()) {
    clearMemberHint(storage);
    return;
  }
  try {
    const account = user.account.trim();
    const displayName =
      typeof user.displayName === "string" && user.displayName.trim()
        ? user.displayName.trim()
        : account;
    storage.setItem(MEMBER_HINT_KEY, JSON.stringify({ account, displayName }));
  } catch {
    // 忽略儲存空間受限（例如無痕模式）
  }
}

/**
 * 清除會員顯示摘要。
 */
export function clearMemberHint(storage = globalThis.sessionStorage) {
  if (!storage) return;
  try {
    storage.removeItem(MEMBER_HINT_KEY);
  } catch {
    // 忽略儲存空間受限
  }
}
