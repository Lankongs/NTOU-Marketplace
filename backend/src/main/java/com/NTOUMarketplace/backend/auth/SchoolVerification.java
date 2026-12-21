package com.NTOUMarketplace.backend.auth;

import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import jakarta.annotation.PostConstruct;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

@Service
public class SchoolVerification {
    enum Status { SENT, LIMITED, UNAVAILABLE }
    record Result(Status status, long retryAfterMs) {}
    private static final String CODES = "registrationCodes";
    private static final String SENDS = "registrationMailAttempts";
    private final SecureRandom random = new SecureRandom();
    private final MongoTemplate mongo;
    private final PasswordEncoder encoder;
    private final JavaMailSender mail;
    private final String sender;
    private final GmailApi gmail;
    private final boolean configured;

    public SchoolVerification(MongoTemplate mongo, PasswordEncoder encoder, JavaMailSender mail, GmailApi gmail,
            @Value("${spring.mail.username}") String sender, @Value("${spring.mail.password}") String password) {
        this.mongo = mongo;
        this.encoder = encoder;
        this.mail = mail;
        this.gmail = gmail;
        this.sender = sender;
        this.configured = !sender.isBlank() && (gmail.enabled() ? gmail.ready() : !password.isBlank());
    }

    @PostConstruct
    void indexes() {
        mongo.getCollection(CODES).createIndex(Indexes.ascending("expires"),
            new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        mongo.getCollection(SENDS).createIndex(Indexes.ascending("sent"),
            new IndexOptions().expireAfter(1L, TimeUnit.DAYS));
    }

    // Single demo server. Reserve the quota before sending, including failed attempts.
    private synchronized Result reserve(String email, String ip, Instant now) {
        var day = Date.from(now.minusSeconds(86400));
        var recent = query(where("email").is(email).and("sent").gt(Date.from(now.minusSeconds(60))));
        var attempt = mongo.findOne(recent, Document.class, SENDS);
        if (attempt != null) {
            return new Result(Status.LIMITED, attempt.getDate("sent").getTime() + 60000 - now.toEpochMilli());
        }
        if (mongo.count(query(where("email").is(email).and("sent").gt(day)), SENDS) >= 5
            || mongo.count(query(where("ip").is(ip).and("sent").gt(Date.from(now.minusSeconds(3600)))), SENDS) >= 20
            || mongo.count(query(where("sent").gt(day)), SENDS) >= 450) return new Result(Status.LIMITED, 0);
        mongo.insert(new Document("email", email).append("ip", ip).append("sent", Date.from(now)), SENDS);
        return new Result(Status.SENT, 0);
    }

    Result send(String email, String ip) {
        if (!configured) return new Result(Status.UNAVAILABLE, 0);
        Instant now = Instant.now();
        var reservation = reserve(email, ip, now);
        if (reservation.status() == Status.LIMITED) return reservation;
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("NTOU拍賣｜註冊驗證碼");
        message.setText("你的註冊驗證碼是 " + code + "，5 分鐘內有效。請勿轉交他人。\n若你沒有申請註冊，請忽略這封信。");
        try {
            if (gmail.enabled()) gmail.send(message);
            else mail.send(message);
        } catch (MailException ex) {
            return new Result(Status.UNAVAILABLE, 0);
        }
        mongo.save(new Document("_id", email).append("hash", encoder.encode(code))
            .append("remaining", 5).append("expires", Date.from(Instant.now().plusSeconds(300))), CODES);
        return new Result(Status.SENT, Math.max(0, now.toEpochMilli() + 60000 - System.currentTimeMillis()));
    }

    public boolean consume(String email, String code) {
        if (code == null || !code.matches("[0-9]{6}")) return false;
        var active = query(where("_id").is(email).and("expires").gt(new Date()).and("remaining").gt(0));
        var entry = mongo.findAndModify(active, new Update().inc("remaining", -1), Document.class, CODES);
        if (entry == null || !encoder.matches(code, entry.getString("hash"))) return false;
        // Only one concurrent registration can consume this exact issuance.
        var exact = query(where("_id").is(email).and("hash").is(entry.getString("hash")).and("expires").gt(new Date()));
        return mongo.findAndRemove(exact, Document.class, CODES) != null;
    }
}
