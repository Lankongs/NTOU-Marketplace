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
 * 競標即時推播服務：依 productId 管理 SSE 訂閱連線，
 * 僅推送公開競標狀態（絕不包含 sellerId、highestBidderId、participantIds）。
 */
@Service
public class AuctionStreamService {

    private static final long DEFAULT_TIMEOUT_MS = 30 * 60 * 1000L;
    private static final Logger log = LoggerFactory.getLogger(AuctionStreamService.class);

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> emittersByProduct =
        new ConcurrentHashMap<>();

    public record AuctionStreamEvent(
            String productId,
            Integer currentPrice,
            int bidCount,
            String status,
            Instant endTime,
            Instant serverTime) {

        public static AuctionStreamEvent from(Product product, Instant serverTime) {
            Integer activePrice = product.getCurrentPrice() != null
                ? product.getCurrentPrice()
                : product.getStartPrice();
            int count = product.getBidCount() != null ? product.getBidCount() : 0;
            return new AuctionStreamEvent(
                product.getId(),
                activePrice,
                count,
                product.getStatus(),
                product.getEndTime(),
                serverTime
            );
        }
    }

    public record AuctionUpdatedEvent(
            String productId,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Instant serverTime) {

        public static AuctionUpdatedEvent from(Product product, Instant serverTime) {
            return new AuctionUpdatedEvent(
                product.getId(),
                product.getName(),
                product.getDesc(),
                product.getShipping(),
                product.getImage(),
                product.getTags(),
                serverTime
            );
        }
    }

    public SseEmitter subscribe(Product product) {
        SseEmitter emitter = new SseEmitter(DEFAULT_TIMEOUT_MS);
        AuctionStreamEvent snapshot = AuctionStreamEvent.from(product, Instant.now());

        if (isEndedStatus(product.getStatus())) {
            try {
                emitter.send(SseEmitter.event()
                    .name("ended")
                    .data(snapshot, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                log.debug("送出已結標快照失敗: productId={}", product.getId(), ex);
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

    public void broadcastBid(Product product) {
        if (product == null || product.getId() == null) {
            return;
        }
        List<SseEmitter> emitters = emittersByProduct.get(product.getId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        AuctionStreamEvent payload = AuctionStreamEvent.from(product, Instant.now());
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                    .name("bid")
                    .data(payload, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                removeEmitter(product.getId(), emitter);
                completeSafely(emitter);
            }
        }
    }

    public void broadcastUpdated(Product product) {
        if (product == null || product.getId() == null) {
            return;
        }
        List<SseEmitter> emitters = emittersByProduct.get(product.getId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        AuctionUpdatedEvent payload = AuctionUpdatedEvent.from(product, Instant.now());
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                    .name("updated")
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
        AuctionStreamEvent payload = AuctionStreamEvent.from(product, Instant.now());
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                    .name("ended")
                    .data(payload, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                log.debug("推播結標事件失敗: productId={}", product.getId(), ex);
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

    private boolean isEndedStatus(String status) {
        return "sold".equals(status) || "delisted".equals(status);
    }

    private void completeSafely(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // 忽略已關閉或已逾時連線的重複關閉例外
        }
    }
}
