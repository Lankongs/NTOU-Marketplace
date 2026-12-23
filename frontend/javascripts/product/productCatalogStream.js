let catalogEventSource = null;
let hasConnectedOnce = false;

function parseStreamPayload(event) {
  try {
    return JSON.parse(event.data);
  } catch {
    return null;
  }
}

export function closeCatalogStream() {
  if (catalogEventSource !== null) {
    catalogEventSource.close();
    catalogEventSource = null;
  }
  hasConnectedOnce = false;
}

export function subscribeCatalogStream({ onEvent, onReconnect } = {}) {
  if (typeof EventSource === "undefined") return;
  if (catalogEventSource !== null && catalogEventSource.readyState !== EventSource.CLOSED) {
    return;
  }

  closeCatalogStream();
  const source = new EventSource("/api/products/stream");
  catalogEventSource = source;

  source.addEventListener("init", () => {
    if (hasConnectedOnce) {
      onReconnect?.();
    }
    hasConnectedOnce = true;
  });

  const handleCatalogEvent = (event) => {
    const data = parseStreamPayload(event);
    if (!data) return;
    onEvent?.(data);
  };

  source.addEventListener("upsert", handleCatalogEvent);
  source.addEventListener("remove", handleCatalogEvent);
}
