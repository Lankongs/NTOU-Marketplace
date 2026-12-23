package com.NTOUMarketplace.backend.auth;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("admin-bootstrap & !demo")
public class AdminBootstrapInitializer implements ApplicationRunner {
    private final MemberRepository members;
    private final PasswordEncoder encoder;
    private final MongoTemplate mongo;

    public AdminBootstrapInitializer(MemberRepository members, PasswordEncoder encoder, MongoTemplate mongo) {
        this.members = members;
        this.encoder = encoder;
        this.mongo = mongo;
    }

    @Override
    @Transactional(transactionManager = "mongoTransactionManager")
    public void run(ApplicationArguments args) {
        provision(System.getenv("NTOU_ADMIN_ACCOUNT"), System.getenv("NTOU_ADMIN_PASSWORD"),
                System.getenv("NTOU_ADMIN_DISPLAY_NAME"));
    }

    void provision(String account, String password, String name) {
        if (account == null || !account.matches("[a-zA-Z0-9_.-]{4,64}") ||
                password == null || password.isBlank() || password.length() < 16 ||
                password.getBytes(StandardCharsets.UTF_8).length > 72 ||
                name == null || name.isBlank() || name.length() > 100) {
            throw new IllegalArgumentException("請設定有效的管理員帳號、密碼與名稱");
        }
        String key = account.toLowerCase(Locale.ROOT);
        if (members.find(key).isPresent()) throw new IllegalStateException("帳號已存在，禁止升級");
        members.create(key, name.strip(), encoder.encode(password));
        long id = members.find(key).orElseThrow().id();
        mongo.insert(new MemberRepository.Role(id, "ADMIN", Instant.now(), "admin-bootstrap"));
    }
}
