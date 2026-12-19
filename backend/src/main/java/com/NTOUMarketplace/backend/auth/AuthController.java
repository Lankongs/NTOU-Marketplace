package com.NTOUMarketplace.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private static final String SCHOOL_EMAIL_DOMAIN = "mail.ntou.edu.tw";
    private final AuthenticationManager manager;
    private final SecurityContextRepository contexts;
    private final MemberRepository members;
    private final LoginThrottle throttle;
    private final PasswordEncoder encoder;
    private final SchoolVerification verification;

    public AuthController(AuthenticationManager manager, SecurityContextRepository contexts,
                          MemberRepository members, LoginThrottle throttle, PasswordEncoder encoder, SchoolVerification verification) {
        this.manager = manager; this.contexts = contexts; this.members = members; this.throttle = throttle;
        this.encoder = encoder;
        this.verification = verification;
    }
    public record LoginRequest(@NotBlank @Size(max=100) String account, @NotBlank @Size(max=72) String password) {}
    public record RegisterRequest(
        @NotBlank @Size(max = 100) String account,
        @NotBlank @Size(max = 100) String displayName,
        @NotBlank @Size(min = 8, max = 72) String password,
        @NotBlank @Email @Size(max = 254) String email,
        String code
    ) {}
    public record MemberView(long id, String account, String displayName, String role, String tradingStatus) {}

    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken csrf) {
        return Map.of("headerName", csrf.getHeaderName(), "token", csrf.getToken());
    }

    public record CodeRequest(@NotBlank @Email @Size(max = 254) String email) {}

    @PostMapping("/registration-code")
    public ResponseEntity<Map<String, String>> sendCode(@Valid @RequestBody CodeRequest body,
            HttpServletRequest request, Authentication authentication) {
        if (authentication != null) return ResponseEntity.status(409).body(Map.of("message", "請先登出再註冊。"));
        String email = body.email().toLowerCase(Locale.ROOT);
        if (!email.endsWith("@" + SCHOOL_EMAIL_DOMAIN)) {
            return ResponseEntity.badRequest().body(Map.of("message", "請使用 @mail.ntou.edu.tw 的海大信箱。"));
        }
        if (members.schoolEmailInUse(email)) return schoolEmailInUse();
        var result = verification.send(email, request.getRemoteAddr());
        String delay = Long.toString(result.retryAfterMs());
        return switch (result.status()) {
            case SENT -> ResponseEntity.ok(Map.of("message", "驗證碼已寄出，請在 5 分鐘內輸入。", "retryAfterMs", delay));
            case LIMITED -> {
                if (result.retryAfterMs() == 0) {
                    yield ResponseEntity.status(429).body(Map.of("message", "已達寄送上限，請稍後再試。"));
                }
                long seconds = (result.retryAfterMs() + 999) / 1000;
                yield ResponseEntity.status(429).header("Retry-After", Long.toString(seconds))
                    .body(Map.of("message", "請再等 " + seconds + " 秒後重寄。", "retryAfterMs", delay));
            }
            case UNAVAILABLE -> ResponseEntity.status(503).body(Map.of("message", "驗證信寄送失敗，請稍後再試或請管理員確認寄信設定。"));
        };
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, String>> register(@Valid @RequestBody RegisterRequest body,
                                                        HttpServletRequest request, Authentication authentication) {
        if (authentication != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "你已登入，請先登出再註冊新帳號。"));
        }
        String account = normalizeAccount(body.account());
        if (!account.matches("[a-z0-9._-]{3,100}")) {
            return ResponseEntity.badRequest().body(Map.of("message", "帳號須為 3 至 100 個英文字母、數字、底線、句點或連字號。"));
        }
        if (body.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            return ResponseEntity.badRequest().body(Map.of("message", "密碼不可超過 72 個 UTF-8 位元組。"));
        }
        int domainStart = body.email().lastIndexOf('@') + 1;
        if (!SCHOOL_EMAIL_DOMAIN.equalsIgnoreCase(body.email().substring(domainStart))) {
            return ResponseEntity.badRequest().body(Map.of("message", "請使用 @mail.ntou.edu.tw 的海大信箱。"));
        }
        String schoolEmail = body.email().toLowerCase(Locale.ROOT);
        if (!throttle.allow("register:" + request.getRemoteAddr())) {
            return ResponseEntity.status(429).header("Retry-After", "900")
                .body(Map.of("message", "註冊嘗試過於頻繁，請於 15 分鐘後再試。"));
        }

        if (members.schoolEmailInUse(schoolEmail)) return schoolEmailInUse();
        try {
            if (members.find(account).isPresent()) {
                return ResponseEntity.status(409).body(Map.of("message", "此帳號已被使用。"));
            }
            if (!verification.consume(schoolEmail, body.code())) {
                return ResponseEntity.badRequest().body(Map.of("message", "驗證碼錯誤或已失效，請確認信箱與最新驗證碼。"));
            }
            members.create(account, body.displayName().strip(), encoder.encode(body.password()), schoolEmail);
        } catch (DuplicateKeyException ex) {
            if (members.schoolEmailInUse(schoolEmail)) return schoolEmailInUse();
            if (members.find(account).isEmpty()) throw ex;
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "此帳號已被使用。"));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("message", "註冊成功，請登入。"));
    }

    private static ResponseEntity<Map<String, String>> schoolEmailInUse() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "此海大信箱已被使用。"));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        if (body.password().getBytes(StandardCharsets.UTF_8).length > 72)
            return ResponseEntity.badRequest().body(Map.of("message", "密碼不可超過 72 個 UTF-8 位元組。"));
        if (!throttle.allow(request.getRemoteAddr()))
            return ResponseEntity.status(429).header("Retry-After", "900").body(Map.of("message", "登入嘗試過於頻繁，請於 15 分鐘後再試。"));
        try {
            var auth = manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(normalizeAccount(body.account()), body.password()));
            // 換掉登入前的 Session，同時使舊 CSRF token 失效，避免沿用舊識別碼。
            var oldSession = request.getSession(false);
            if (oldSession != null) oldSession.invalidate();
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(auth);
            SecurityContextHolder.setContext(context);
            contexts.saveContext(context, request, response);
            throttle.success(request.getRemoteAddr());
            return ResponseEntity.ok(Map.of("user", view(auth)));
        } catch (AuthenticationException ex) {
            return ResponseEntity.status(401).body(Map.of("message", "帳號或密碼錯誤。"));
        }
    }

    private static String normalizeAccount(String account) {
        return account.trim().toLowerCase(Locale.ROOT);
    }

    @GetMapping("/me")
    public Map<String, MemberView> me(Authentication auth) { return Map.of("user", view(auth)); }
    private MemberView view(Authentication auth) {
        var user = members.find(auth.getName()).orElseThrow();
        return new MemberView(user.id(), user.account(), user.displayName(),
            members.isAdmin(user.id()) ? "ADMIN" : "MEMBER",
            members.isSuspended(user.id()) ? "SUSPENDED" : "ACTIVE");
    }
}
