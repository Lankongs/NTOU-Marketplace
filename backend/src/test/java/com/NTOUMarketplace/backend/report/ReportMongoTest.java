package com.NTOUMarketplace.backend.report;

import com.mongodb.client.MongoClients;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.moderation.*;
import com.NTOUMarketplace.backend.notification.Notification;
import java.util.*;
import java.util.concurrent.*;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.*;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="NTOU_LOCAL_REPORT_TEST", matches="1")
class ReportMongoTest {
    // Explicit opt-in, fixed loopback, dedicated replica set and disposable database only.
    @Test void rollbackRaceAndRestore() throws Exception {
        String uri = "mongodb://127.0.0.1:37941/?directConnection=true&replicaSet=localTest&serverSelectionTimeoutMS=5000";
        try (var client = MongoClients.create(uri)) {
            var hello = client.getDatabase("admin").runCommand(new Document("hello", 1));
            assertEquals("localTest", hello.getString("setName"));
            assertEquals(List.of("localhost:37941"), hello.get("hosts"));
            String name = "ntou_report_it_" + UUID.randomUUID().toString().replace("-", "");
            var factory = new SimpleMongoClientDatabaseFactory(client, name);
            var db = new MongoTemplate(factory);
            var tx = new TransactionTemplate(new MongoTransactionManager(factory));
            var pool = Executors.newFixedThreadPool(2);
            try {
                var members = new MemberRepository(db);
                var service = new ReportService(db, members, new ReportEligibilityService(db));
                service.indexes();
                for (long i = 1; i <= 3; i++) db.insert(new MemberRepository.Member(i, "u" + i, "會員", "hash", null, null));
                db.insert(new MemberRepository.Role(1, "ADMIN", java.time.Instant.now(), "test"));
                db.createCollection(Notification.class);
                db.getCollection("orders").insertOne(Document.parse(
                    "{_id:'order',buyerId:2,sellerId:3,status:'processing',items:[{name:'book',productId:'item',quantity:1}]}"));
                var manager = new UsernamePasswordAuthenticationToken("u1", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
                var buyer = new UsernamePasswordAuthenticationToken("u2", null, List.of(new SimpleGrantedAuthority("ROLE_MEMBER")));
                var input = new ReportService.Submission("order", null, Report.Violation.OTHER, "說明", "證據");
                var row = tx.execute(s -> service.submit(buyer, input));
                assertThrows(DuplicateKeyException.class, () -> tx.execute(s -> service.submit(buyer, input)));
                assertEquals(1, db.count(new Query(), Notification.class));
                var review = new ReportService.Review(Report.Decision.SUSPEND, "理由");
                tx.executeWithoutResult(s -> {
                    service.review(manager, row.id(), review);
                    s.setRollbackOnly();
                });
                assertEquals("PENDING", service.detail(row.id(), 2L).status());
                assertFalse(members.isSuspended(3));
                assertEquals(0, db.count(new Query(), DisciplinaryAction.class));
                assertEquals(1, db.count(new Query(), Notification.class));

                var start = new CyclicBarrier(2);
                Callable<Boolean> race = () -> {
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        tx.execute(s -> service.review(manager, row.id(), review));
                        return true;
                    } catch (RuntimeException ex) {
                        if (!(ex instanceof org.springframework.web.server.ResponseStatusException) &&
                                !(ex instanceof org.springframework.dao.DataAccessException)) throw ex;
                        return false;
                    }
                };
                var a = pool.submit(race);
                var b = pool.submit(race);
                assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
                assertTrue(members.isSuspended(3));
                assertEquals(1, service.history(3,0).size());
                assertEquals(1, service.suspensions(0).size());
                assertEquals(1, service.reports(2L, "CONFIRMED", 0).size());
                assertEquals(3, db.count(new Query(), Notification.class));
                tx.execute(s -> service.restore(manager, 3, new ReportService.Restore("已處理",1L)));
                assertFalse(members.isSuspended(3));
                assertEquals(2, service.history(3,0).size());
                assertEquals(4, db.count(new Query(), Notification.class));
            } finally {
                pool.shutdownNow();
                client.getDatabase(name).drop();
            }
        }
    }
}
