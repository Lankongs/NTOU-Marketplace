function resolveEffectivePrice(product) {
  if (!product) return 0;
  if (product.type === "auction") {
    const candidate = product.currentPrice ?? product.startPrice ?? 0;
    return Number.isFinite(Number(candidate)) ? Number(candidate) : 0;
  }
  const candidate = product.price ?? 0;
  return Number.isFinite(Number(candidate)) ? Number(candidate) : 0;
}

export function matchesCatalogFilters(product, filters = {}) {
  if (!product || !product.id) return false;
  if (product.status === "delisted") return false;

  const keyword = typeof filters.keyword === "string" ? filters.keyword.trim().toLowerCase() : "";
  if (keyword) {
    const nameMatch = String(product.name ?? "").toLowerCase().includes(keyword);
    const descMatch = String(product.desc ?? "").toLowerCase().includes(keyword);
    if (!nameMatch && !descMatch) return false;
  }

  if (filters.type && product.type !== filters.type) {
    return false;
  }

  if (filters.tag) {
    const tags = Array.isArray(product.tags) ? product.tags : [];
    if (!tags.includes(filters.tag)) return false;
  }

  if (filters.status === "selling") {
    if (product.status && product.status !== "selling") return false;
  } else if (filters.status === "sold") {
    if (product.status !== "sold") return false;
  }

  return true;
}

function sortCatalogProducts(products, sort) {
  if (sort !== "price_asc" && sort !== "price_desc") {
    return products;
  }
  const dir = sort === "price_asc" ? 1 : -1;
  return [...products].sort((a, b) => (resolveEffectivePrice(a) - resolveEffectivePrice(b)) * dir);
}

/**
 * 將後端推播的公開商品列表事件（upsert / remove）依目前篩選與排序規則套用至前端陣列。
 */
export function applyCatalogEvent(products, event, filters = {}) {
  const list = Array.isArray(products) ? products : [];
  if (!event || !event.action) {
    return { products: list, changed: false };
  }

  const targetId = event.productId != null ? String(event.productId) : String(event.product?.id ?? "");
  if (!targetId) {
    return { products: list, changed: false };
  }

  const existingIndex = list.findIndex((item) => String(item.id) === targetId);

  if (event.action === "remove") {
    if (existingIndex === -1) {
      return { products: list, changed: false };
    }
    const next = list.filter((item) => String(item.id) !== targetId);
    return { products: next, changed: true };
  }

  if (event.action === "upsert" && event.product) {
    const incoming = { ...event.product, id: String(event.product.id ?? targetId) };
    const matches = matchesCatalogFilters(incoming, filters);

    if (!matches) {
      if (existingIndex === -1) {
        return { products: list, changed: false };
      }
      const next = list.filter((item) => String(item.id) !== targetId);
      return { products: next, changed: true };
    }

    let next;
    if (existingIndex !== -1) {
      next = [...list];
      next[existingIndex] = incoming;
    } else {
      next = [incoming, ...list];
    }

    return {
      products: sortCatalogProducts(next, filters.sort),
      changed: true,
    };
  }

  return { products: list, changed: false };
}
