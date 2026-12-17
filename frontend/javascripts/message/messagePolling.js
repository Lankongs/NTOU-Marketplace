export function createPolling(sync, onError, interval = 1000) {
  const backoff = [5000, 10000, 30000];
  let timer, running;
  let enabled = false;
  let immediate = false;
  let failures = 0;

  function schedule(delay) {
    clearTimeout(timer);
    // 暫停後的舊請求可能還沒結束，由它收尾後再排下一輪。
    if (enabled && !running) timer = setTimeout(run, delay);
  }

  async function run() {
    const controller = new AbortController();
    running = controller;
    immediate = false;
    let delay = interval;
    try {
      await sync(controller.signal);
      if (!controller.signal.aborted) failures = 0;
    } catch (error) {
      if (!controller.signal.aborted) {
        if (error.status === 401) enabled = false;
        // 連續失敗逐步延長間隔，成功後恢復平時間隔。
        else delay = backoff[Math.min(failures++, backoff.length - 1)];
        onError(error);
      }
    } finally {
      running = null;
      schedule(immediate ? 0 : delay);
    }
  }

  return {
    resume(now = true) {
      enabled = true;
      immediate = now;
      schedule(now ? 0 : interval);
    },
    pause() {
      enabled = false;
      immediate = false;
      clearTimeout(timer);
      running?.abort();
    }
  };
}
