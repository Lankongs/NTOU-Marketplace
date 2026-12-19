package com.NTOUMarketplace.backend.notification;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import com.NTOUMarketplace.backend.auth.AsyncDiagSupport;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class OrderNotificationStream implements HttpSessionListener {
    private record SessionSubscription(long memberId, SseEmitter emitter) {}

    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>> subscribers =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SessionSubscription>> subscribersBySession =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<SseEmitter, String> sessionByEmitter =
            new ConcurrentHashMap<>();

    public SseEmitter subscribe(long memberId) {
        return subscribe(memberId, null);
    }

    public SseEmitter subscribe(long memberId, String sessionId) {
        var emitter = new SseEmitter(120_000L);
        String sseId = AsyncDiagSupport.nextSseId();
        long startNanos = System.nanoTime();
        String sessionHash = AsyncDiagSupport.currentSessionHash();
        boolean authenticated = AsyncDiagSupport.isCurrentAuthenticated();
        AsyncDiagSupport.logSse("open", sseId, "authenticated=" + authenticated + " sessionHash=" + sessionHash);
        emitter.onCompletion(() -> {
            AsyncDiagSupport.logSse("onCompletion", sseId, "elapsedMs=" + ((System.nanoTime() - startNanos) / 1_000_000L) + " sessionHash=" + sessionHash);
            remove(memberId, emitter);
        });
        emitter.onTimeout(() -> {
            AsyncDiagSupport.logSse("onTimeout", sseId, "elapsedMs=" + ((System.nanoTime() - startNanos) / 1_000_000L) + " sessionHash=" + sessionHash);
            remove(memberId, emitter);
            completeSafely(emitter);
        });
        emitter.onError(error -> {
            AsyncDiagSupport.logSse("onError", sseId, "elapsedMs=" + ((System.nanoTime() - startNanos) / 1_000_000L) + " error=" + (error == null ? "null" : error.getClass().getSimpleName()) + " sessionHash=" + sessionHash);
            remove(memberId, emitter);
        });

        subscribers.compute(memberId, (id, connections) -> {
            var active = connections == null ? new CopyOnWriteArrayList<SseEmitter>() : connections;
            active.add(emitter);
            return active;
        });
        if (sessionId != null && !sessionId.isBlank()) {
            sessionByEmitter.put(emitter, sessionId);
            subscribersBySession.compute(sessionId, (id, subs) -> {
                var active = subs == null ? new CopyOnWriteArrayList<SessionSubscription>() : subs;
                active.add(new SessionSubscription(memberId, emitter));
                return active;
            });
        }

        // 先註冊再送出連線訊號，讓瀏覽器重查連線前可能漏掉的通知。
        send(memberId, emitter, SseEmitter.event().name("ready").data("ready"));
        return emitter;
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent se) {
        if (se == null || se.getSession() == null) {
            return;
        }
        try {
            closeSession(se.getSession().getId());
        } catch (IllegalStateException ignored) {
        }
    }

    public void closeSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        var subs = subscribersBySession.remove(sessionId);
        if (subs == null) {
            return;
        }
        for (SessionSubscription sub : subs) {
            remove(sub.memberId(), sub.emitter());
            completeSafely(sub.emitter());
        }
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
            completeSafely(emitter);
        }
    }

    private void remove(long memberId, SseEmitter emitter) {
        subscribers.computeIfPresent(memberId, (id, connections) -> {
            connections.remove(emitter);
            return connections.isEmpty() ? null : connections;
        });
        String sessionId = sessionByEmitter.remove(emitter);
        if (sessionId != null) {
            subscribersBySession.computeIfPresent(sessionId, (id, subs) -> {
                subs.removeIf(sub -> sub.emitter() == emitter);
                return subs.isEmpty() ? null : subs;
            });
        }
    }

    private void completeSafely(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
        }
    }
}
