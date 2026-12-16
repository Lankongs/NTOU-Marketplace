package com.NTOUMarketplace.backend.product;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 公開商品列表即時推播服務：管理首頁公開列表 SSE 訂閱連線，
 * 僅推送公開商品摘要資訊（透過 ProductSummaryView，不含 sellerId 等敏感欄位）。
 */
@Service
public class ProductCatalogStreamService {

    private static final long DEFAULT_TIMEOUT_MS = 30 * 60 * 1000L;
    private static final Logger log = LoggerFactory.getLogger(ProductCatalogStreamService.class);

    private final CopyOnWriteArrayList<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    public record ProductCatalogEvent(
            String action,
            String productId,
            ProductSummaryView product,
            Instant serverTime) {
    }

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(DEFAULT_TIMEOUT_MS);
        emitters.add(emitter);

        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> {
            emitters.remove(emitter);
            completeSafely(emitter);
        });
        emitter.onError(ex -> emitters.remove(emitter));

        try {
            emitter.send(SseEmitter.event()
                .name("init")
                .data(Map.of("serverTime", Instant.now()), MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            emitters.remove(emitter);
            completeSafely(emitter);
        }

        return emitter;
    }

    public void broadcastUpsert(Product product) {
        if (product == null || product.getId() == null || "delisted".equals(product.getStatus())) {
            return;
        }
        if (emitters.isEmpty()) {
            return;
        }
        ProductCatalogEvent payload = new ProductCatalogEvent(
            "upsert",
            product.getId(),
            ProductSummaryView.from(product),
            Instant.now()
        );
        broadcast("upsert", payload);
    }

    public void broadcastRemove(Product product) {
        if (product == null || product.getId() == null) {
            return;
        }
        if (emitters.isEmpty()) {
            return;
        }
        ProductCatalogEvent payload = new ProductCatalogEvent(
            "remove",
            product.getId(),
            null,
            Instant.now()
        );
        broadcast("remove", payload);
    }

    int subscriberCount() {
        return emitters.size();
    }

    private void broadcast(String eventName, ProductCatalogEvent payload) {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                    .name(eventName)
                    .data(payload, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                log.debug("推播公開商品列表事件失敗: event={}, productId={}", eventName, payload.productId(), ex);
                emitters.remove(emitter);
                completeSafely(emitter);
            }
        }
    }

    private void completeSafely(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // 忽略已關閉或已逾時連線的重複關閉例外
        }
    }
}
