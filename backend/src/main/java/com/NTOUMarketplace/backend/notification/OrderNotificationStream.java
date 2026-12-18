package com.NTOUMarketplace.backend.notification;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class OrderNotificationStream {
    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>> subscribers =
            new ConcurrentHashMap<>();

    public SseEmitter subscribe(long memberId) {
        var emitter = new SseEmitter(120_000L);
        emitter.onCompletion(() -> remove(memberId, emitter));
        emitter.onTimeout(emitter::complete);
        emitter.onError(error -> remove(memberId, emitter));

        subscribers.compute(memberId, (id, connections) -> {
            var active = connections == null ? new CopyOnWriteArrayList<SseEmitter>() : connections;
            active.add(emitter);
            return active;
        });

        // 先註冊再送出連線訊號，讓瀏覽器重查連線前可能漏掉的通知。
        send(memberId, emitter, SseEmitter.event().name("ready").data("ready"));
        return emitter;
    }

    public void notifySeller(long sellerId) {
        broadcast(sellerId, "order-placed");
    }

    public void auctionChanged(long memberId) {
        broadcast(memberId, "auction-changed");
    }

    // 共用既有 SSE 連線，只提醒收件會員重新查詢通知。
    public void chatChanged(long memberId) {
        broadcast(memberId, "chat-message");
    }

    public void orderChanged(long memberId) {
        broadcast(memberId, "order-changed");
    }

    private void broadcast(long sellerId, String eventName) {
        List<SseEmitter> connections = subscribers.get(sellerId);
        if (connections == null) {
            return;
        }
        for (SseEmitter emitter : connections) {
            send(sellerId, emitter, SseEmitter.event().name(eventName).data("changed"));
        }
    }

    private void send(long memberId, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException ex) {
            remove(memberId, emitter);
        } catch (IllegalStateException ex) {
            remove(memberId, emitter);
            emitter.complete();
        }
    }

    private void remove(long memberId, SseEmitter emitter) {
        subscribers.computeIfPresent(memberId, (id, connections) -> {
            connections.remove(emitter);
            return connections.isEmpty() ? null : connections;
        });
    }
}
