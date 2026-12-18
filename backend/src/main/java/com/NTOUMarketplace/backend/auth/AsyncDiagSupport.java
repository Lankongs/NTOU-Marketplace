package com.NTOUMarketplace.backend.auth;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Configuration
public class AsyncDiagSupport {
    private static final Logger log = LoggerFactory.getLogger("ASYNC_DIAG");
    private static final AtomicLong SSE_SEQ = new AtomicLong(0);
    private static final String LOGGED_RELOGIN_ATTR = "ASYNC_DIAG_RELOGIN_LOGGED";

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        log.info("[ASYNC-DIAG] ts={} active", OffsetDateTime.now());
    }

    public static String nextSseId() { return "sse#" + SSE_SEQ.incrementAndGet(); }

    public static String sessionHash(HttpSession session) {
        if (session == null) return "none";
        String id;
        try { id = session.getId(); } catch (IllegalStateException ex) { return "invalidated"; }
        if (id == null) return "none";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(8);
            for (int i = 0; i < 4; i++) sb.append(String.format("%02x", digest[i]));
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) { return "err"; }
    }

    public static String currentSessionHash() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra
                ? sessionHash(sra.getRequest().getSession(false)) : "none";
    }

    public static boolean isCurrentAuthenticated() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
    }

    public static void logSse(String event, String sseId, String details) {
        log.info("[ASYNC-DIAG] ts={} sse event={} id={} {}", OffsetDateTime.now(), event, sseId, details);
    }

    public static void logSessionInvalidation(String reason, HttpSession session) {
        if ("re-login".equals(reason) && RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra) {
            sra.getRequest().setAttribute(LOGGED_RELOGIN_ATTR, Boolean.TRUE);
        }
        log.info("[ASYNC-DIAG] ts={} session-invalidated reason={} sessionHash={}",
                OffsetDateTime.now(), reason, sessionHash(session));
    }

    @Bean
    ServletListenerRegistrationBean<HttpSessionListener> asyncDiagSessionListener() {
        return new ServletListenerRegistrationBean<>(new HttpSessionListener() {
            @Override
            public void sessionDestroyed(HttpSessionEvent se) {
                String hash = sessionHash(se.getSession());
                if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra) {
                    HttpServletRequest req = sra.getRequest();
                    if (Boolean.TRUE.equals(req.getAttribute(LOGGED_RELOGIN_ATTR))) return;
                    String uri = req.getRequestURI();
                    String reason = "/api/auth/logout".equals(uri) ? "logout"
                            : "/api/auth/login".equals(uri) ? "re-login" : "invalidate:" + uri;
                    log.info("[ASYNC-DIAG] ts={} session-invalidated reason={} sessionHash={}", OffsetDateTime.now(), reason, hash);
                } else {
                    log.info("[ASYNC-DIAG] ts={} session-invalidated reason=expired sessionHash={}", OffsetDateTime.now(), hash);
                }
            }
        });
    }

    @Bean
    FilterRegistrationBean<Filter> asyncDiagFilter() {
        var reg = new FilterRegistrationBean<Filter>();
        reg.setDispatcherTypes(EnumSet.of(DispatcherType.ASYNC));
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE);
        reg.setFilter((request, response, chain) -> {
            HttpServletRequest req = (HttpServletRequest) request;
            HttpServletResponse res = (HttpServletResponse) response;
            HttpSession session = req.getSession(false);
            boolean sessionExists = session != null;
            String sHash = sessionHash(session);
            log.info("[ASYNC-DIAG] ts={} async-dispatch phase=enter uri={} dispatcher={} sessionExists={} sessionHash={} authType={} responseCommitted={}",
                    OffsetDateTime.now(), req.getRequestURI(), req.getDispatcherType(),
                    sessionExists, sHash, resolveAuthType(session), res.isCommitted());
            try {
                chain.doFilter(request, response);
            } catch (Throwable ex) {
                Throwable root = ex;
                while (root.getCause() != null && root.getCause() != root) root = root.getCause();
                log.warn("[ASYNC-DIAG] ts={} async-dispatch phase=error uri={} dispatcher={} sessionExists={} sessionHash={} authType={} responseCommitted={} ex={} rootCause={}",
                        OffsetDateTime.now(), req.getRequestURI(), req.getDispatcherType(),
                        sessionExists, sHash, resolveAuthType(req.getSession(false)), res.isCommitted(),
                        ex.getClass().getSimpleName(), root.getClass().getSimpleName() + ":" + root.getMessage());
                throw ex;
            }
        });
        return reg;
    }

    private static String resolveAuthType(HttpSession session) {
        if (session != null) {
            try {
                Object ctx = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
                if (ctx instanceof SecurityContext sc && sc.getAuthentication() != null) {
                    Authentication a = sc.getAuthentication();
                    return a.getClass().getSimpleName() + "(anonymous=" + (a instanceof AnonymousAuthenticationToken) + ")";
                }
            } catch (IllegalStateException ex) { return "session-invalidated"; }
        }
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a == null ? "none(anonymous=true)" : a.getClass().getSimpleName() + "(anonymous=" + (a instanceof AnonymousAuthenticationToken) + ")";
    }
}
