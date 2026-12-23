package com.NTOUMarketplace.backend.product;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 直購商品即時推播服務：依 productId 管理 SSE 訂閱連線，
 * 僅推送公開庫存與狀態資訊（絕不包含 sellerId 等敏感欄位）。
 */
@Service
public class DirectProductStreamService {

    private static final long DEFAULT_TIMEOUT_MS = 30 * 60 * 1000L;
    private static final Logger log = LoggerFactory.getLogger(DirectProductStreamService.class);

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> emittersByProduct =
        new ConcurrentHashMap<>();

    public record DirectStreamEvent(
            String productId,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer price,
            Integer quantity,
            String status,
            Instant serverTime) {

        public static DirectStreamEvent from(Product product, Instant serverTime) {
            int qty = product.getQuantity() != null ? Math.max(0, product.getQuantity()) : 0;
            return new DirectStreamEvent(
                product.getId(),
                product.getName(),
                product.getDesc(),
                product.getShipping(),
                product.getImage(),
                product.getTags(),
                product.getPrice(),
                qty,
                product.getStatus(),
                serverTime
            );
        }
    }

    public SseEmitter subscribe(Product product) {
        SseEmitter emitter = new SseEmitter(DEFAULT_TIMEOUT_MS);
        DirectStreamEvent snapshot = DirectStreamEvent.from(product, Instant.now());

        if (isEndedProduct(product)) {
            try {
                emitter.send(SseEmitter.event()
                    .name("ended")
                    .data(snapshot, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                log.debug("送出直購商品已結束快照失敗: productId={}", product.getId(), ex);
            } finally {
                completeSafely(emitter);
            }
            return emitter;
        }

        String productId = product.getId();
        CopyOnWriteArrayList<SseEmitter> list =
            emittersByProduct.computeIfAbsent(productId, key -> new CopyOnWriteArrayList<>());
        list.add(emitter);

        emitter.onCompletion(() -> removeEmitter(productId, emitter));
        emitter.onTimeout(() -> {
            removeEmitter(productId, emitter);
            completeSafely(emitter);
        });
        emitter.onError(ex -> removeEmitter(productId, emitter));

        try {
            emitter.send(SseEmitter.event()
                .name("init")
                .data(snapshot, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            removeEmitter(productId, emitter);
            completeSafely(emitter);
        }

        return emitter;
    }

    public void broadcastStockUpdate(Product product) {
        if (product == null || product.getId() == null) {
            return;
        }
        if (isEndedProduct(product)) {
            broadcastEnded(product);
            return;
        }
        List<SseEmitter> emitters = emittersByProduct.get(product.getId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        DirectStreamEvent payload = DirectStreamEvent.from(product, Instant.now());
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                    .name("stock")
                    .data(payload, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                removeEmitter(product.getId(), emitter);
                completeSafely(emitter);
            }
        }
    }

    public void broadcastEnded(Product product) {
        if (product == null || product.getId() == null) {
            return;
        }
        CopyOnWriteArrayList<SseEmitter> emitters = emittersByProduct.remove(product.getId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        DirectStreamEvent payload = DirectStreamEvent.from(product, Instant.now());
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                    .name("ended")
                    .data(payload, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                log.debug("推播直購商品結束事件失敗: productId={}", product.getId(), ex);
            } finally {
                completeSafely(emitter);
            }
        }
    }

    int subscriberCount(String productId) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByProduct.get(productId);
        return list == null ? 0 : list.size();
    }

    private void removeEmitter(String productId, SseEmitter emitter) {
        emittersByProduct.computeIfPresent(productId, (key, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }

    private boolean isEndedProduct(Product product) {
        return "sold".equals(product.getStatus())
            || "delisted".equals(product.getStatus())
            || product.getQuantity() == null
            || product.getQuantity() <= 0;
    }

    private void completeSafely(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // 忽略已關閉或已逾時連線的重複關閉例外
        }
    }
}
