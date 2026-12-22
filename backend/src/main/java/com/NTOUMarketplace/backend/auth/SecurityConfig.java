package com.NTOUMarketplace.backend.auth;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class SecurityConfig {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean UserDetailsService members(MemberRepository repository) {
        return account -> {
            var member = repository.find(account).orElseThrow(() -> new UsernameNotFoundException("帳號或密碼錯誤"));
            return User.withUsername(member.account()).password(member.passwordHash()).roles(repository.isAdmin(member.id()) ? "ADMIN" : "MEMBER").build();
        };
    }
    @Bean AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder encoder) {
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }
    @Bean SecurityContextRepository securityContextRepository() { return new HttpSessionSecurityContextRepository(); }

    static void error(HttpServletResponse response, int status, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    @Bean SecurityFilterChain security(HttpSecurity http, SecurityContextRepository contexts) throws Exception {
        return http
            .securityContext(context -> context.securityContextRepository(contexts))
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                .requestMatchers("/api/auth/csrf", "/api/auth/login").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/registration-code").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/products/mine").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/products", "/api/products/categories", "/api/products/stream", "/api/products/*", "/api/products/images/*", "/api/products/*/stream").permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/me/auctions", "/api/auction-awards/**", "/api/reports/**", "/api/moderation/**").hasRole("MEMBER")
                .requestMatchers(HttpMethod.POST, "/api/products", "/api/products/*/bids", "/api/products/*/republish", "/api/orders").hasRole("MEMBER")
                .requestMatchers(HttpMethod.GET, "/api/reviews/products/*").permitAll()
                .requestMatchers("/api/**", "/home").authenticated()
                .requestMatchers(SecurityConfig::isProtectedPageRequest).authenticated()
                .anyRequest().permitAll())
            // 保留預設 Session CSRF 保護。前端先取得 token，再透過回傳的 headerName 傳送。
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint((req, res, ex) -> {
                    if (req.getRequestURI().startsWith("/api/")) error(res, 401, "請先登入。");
                    else res.sendRedirect("/login.html");
                })
                .accessDeniedHandler((req, res, ex) -> error(res, 403, "驗證已失效，請重新整理後再試。")))
            .requestCache(cache -> cache.disable())
            .logout(logout -> logout.logoutUrl("/api/auth/logout")
                .invalidateHttpSession(true).clearAuthentication(true).deleteCookies("JSESSIONID")
                .logoutSuccessHandler((req, res, auth) -> {
                    res.setContentType("application/json;charset=UTF-8");
                    res.getWriter().write("{\"message\":\"已登出。\"}");
                }))
            .addFilterAfter(adminOnlyPageFilter(), AuthorizationFilter.class)
            .build();
    }

    private static OncePerRequestFilter adminOnlyPageFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                String method = request.getMethod();
                if ("GET".equals(method) || "HEAD".equals(method)) {
                    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                    boolean isAdmin = auth != null && auth.isAuthenticated()
                        && auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
                    if (isAdmin && isAdminBlockedPage(request.getRequestURI())) {
                        response.sendRedirect("/admin.html");
                        return;
                    }
                }
                chain.doFilter(request, response);
            }
        };
    }

    private static final Set<String> PROTECTED_PAGES = Set.of(
        "/cart.html", "/checkout.html", "/selfPage.html",
        "/messages.html", "/notifications.html", "/myReports.html",
        "/addProducts.html", "/admin.html"
    );
    private static final Set<String> DEMO_ALLOWED_PAGES = Set.of(
        "/cart.html", "/checkout.html", "/addProducts.html"
    );

    private static boolean isProtectedPageRequest(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null || !PROTECTED_PAGES.contains(path)) return false;
        String demo = request.getParameter("demo");
        if (DEMO_ALLOWED_PAGES.contains(path) && ("1".equals(demo) || "multi".equals(demo))) {
            return false;
        }
        return true;
    }

    private static boolean isAdminBlockedPage(String path) {
        if (path == null || "/admin.html".equals(path) || path.startsWith("/api/")) return false;
        return "/".equals(path)
            || "/home".equals(path)
            || "/login".equals(path)
            || path.endsWith(".html")
            || path.endsWith("/");
    }
}
