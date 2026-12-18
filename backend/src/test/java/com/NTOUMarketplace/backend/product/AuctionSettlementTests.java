package com.NTOUMarketplace.backend.product;

import static org.junit.jupiter.api.Assertions.*;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.NTOUMarketplace.backend.MongoIntegrationTest;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.notification.NotificationType;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
@TestPropertySource(properties = "auction.settlement.enabled=false")
class AuctionSettlementTests extends MongoIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private MongoTemplate mongo;

    @Autowired
    private MemberRepository members;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private AuctionService auctionService;

    @Autowired
    private NotificationService notifications;

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mongo.getCollection("products").deleteMany(new Document());
        mongo.getCollection("notifications").deleteMany(new Document());
        if (members.find("winner-a").isEmpty()) {
            members.create("winner-a", "得標買家", encoder.encode("Winner123!"), "winner-a@mail.ntou.edu.tw");
        }
    }

    private HttpClient newClient() {
        return HttpClient.newBuilder()
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + port + path)
        ).timeout(Duration.ofSeconds(15));
    }

    @Test
    void settlesExpiredAuctionsWithAndWithoutWinnerAndSkipsActiveOnes() {
        long sellerId = members.find("demo").orElseThrow().id();
        long winnerId = members.find("winner-a").orElseThrow().id();

        mongo.getCollection("products").insertMany(List.of(
            new Document("_id", "settle-with-winner")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "有得標者耳機")
                .append("status", "selling")
                .append("startPrice", 500)
                .append("currentPrice", 700)
                .append("bidIncrement", 50)
                .append("highestBidderId", winnerId)
                .append("bidCount", 2)
                .append("participantIds", List.of(winnerId, 900000001L, 900000001L))
                .append("endTime", Instant.now().minus(Duration.ofMinutes(1))),

            new Document("_id", "settle-no-bids")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "流標鍵盤")
                .append("status", "selling")
                .append("startPrice", 800)
                .append("currentPrice", 800)
                .append("bidIncrement", 50)
                .append("bidCount", 0)
                .append("participantIds", List.of())
                .append("endTime", Instant.now().minus(Duration.ofSeconds(30))),

            new Document("_id", "settle-still-open")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "未到期腳踏車")
                .append("status", "selling")
                .append("startPrice", 1000)
                .append("currentPrice", 1000)
                .append("bidIncrement", 50)
                .append("endTime", Instant.now().plus(Duration.ofHours(1)))
        ));

        int settledCount = auctionService.settleExpiredAuctions();
        assertEquals(2, settledCount);

        assertEquals("sold", productRepository.findById("settle-with-winner").orElseThrow().getStatus());
        assertEquals("delisted", productRepository.findById("settle-no-bids").orElseThrow().getStatus());
        assertEquals("selling", productRepository.findById("settle-still-open").orElseThrow().getStatus());

        var loserNotifs = notifications.getNotifications(900000001L);
        assertEquals(1, loserNotifs.size());
        assertEquals("AUCTION_LOST", loserNotifs.get(0).getType());
        var winnerNotifs = notifications.getNotifications(winnerId);
        assertEquals(1, winnerNotifs.size());
        assertEquals(NotificationType.AUCTION_WON.name(), winnerNotifs.get(0).getType());
        assertEquals("settle-with-winner", winnerNotifs.get(0).getTargetId());

        var sellerNotifs = notifications.getNotifications(sellerId);
        assertEquals(2, sellerNotifs.size());
        assertTrue(sellerNotifs.stream().allMatch(n -> NotificationType.AUCTION_ENDED.name().equals(n.getType())));

        // 再次執行排程不應重複結算或重發通知
        assertEquals(0, auctionService.settleExpiredAuctions());
        assertEquals(1, notifications.getNotifications(winnerId).size());
        assertEquals(2, notifications.getNotifications(sellerId).size());
    }

    @Test
    void concurrentSettlementSendsNotificationsOnlyOnce() throws Exception {
        long sellerId = members.find("demo").orElseThrow().id();
        long winnerId = members.find("winner-a").orElseThrow().id();

        mongo.getCollection("products").insertOne(
            new Document("_id", "settle-concurrent")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "併發結標測試機")
                .append("status", "selling")
                .append("startPrice", 1000)
                .append("currentPrice", 1200)
                .append("bidIncrement", 50)
                .append("highestBidderId", winnerId)
                .append("bidCount", 3)
                .append("participantIds", List.of(winnerId))
                .append("endTime", Instant.now().minus(Duration.ofSeconds(5)))
        );

        Product snapshot = productRepository.findById("settle-concurrent").orElseThrow();
        int threads = 8;
        var executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    ready.countDown();
                    start.await();
                    return auctionService.settleIfExpired(snapshot).getStatus();
                });
            }
            var futures = new ArrayList<java.util.concurrent.Future<String>>();
            for (var task : tasks) {
                futures.add(executor.submit(task));
            }
            ready.await();
            start.countDown();

            for (var future : futures) {
                assertEquals("sold", future.get());
            }
        } finally {
            executor.shutdownNow();
        }

        // 無論多少執行緒同時觸發結標，得標者與賣家皆嚴格只收到 1 封通知
        assertEquals(1, notifications.getNotifications(winnerId).size());
        assertEquals(1, notifications.getNotifications(sellerId).size());
    }

    @Test
    void lazySettlementWorksOnGetDetailAndExpiredBidAttempt() throws Exception {
        long sellerId = members.find("demo").orElseThrow().id();
        long winnerId = members.find("winner-a").orElseThrow().id();

        mongo.getCollection("products").insertMany(List.of(
            new Document("_id", "lazy-get-auction")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "查詢觸發結標商品")
                .append("status", "selling")
                .append("startPrice", 500)
                .append("currentPrice", 600)
                .append("bidIncrement", 50)
                .append("highestBidderId", winnerId)
                .append("bidCount", 1)
                .append("participantIds", List.of(winnerId))
                .append("endTime", Instant.now().minus(Duration.ofSeconds(10))),

            new Document("_id", "lazy-bid-auction")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "出價觸發結標商品")
                .append("status", "selling")
                .append("startPrice", 500)
                .append("currentPrice", 500)
                .append("bidIncrement", 50)
                .append("bidCount", 0)
                .append("participantIds", List.of())
                .append("endTime", Instant.now().minus(Duration.ofSeconds(10)))
        ));

        // 1. 訪客呼叫 GET /api/products/{id} 觸發懶結算並直接拿到 sold
        HttpClient guest = newClient();
        var getResp = guest.send(
            request("/api/products/lazy-get-auction").GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, getResp.statusCode(), getResp.body());
        assertEquals("sold", json.readTree(getResp.body()).get("status").asText());
        assertEquals("sold", productRepository.findById("lazy-get-auction").orElseThrow().getStatus());

        // 2. 買家對已到期商品嘗試出價：回傳 409 且順手將資料庫結算為 delisted
        HttpClient bidder = newClient();
        JsonNode csrf1 = json.readTree(
            bidder.send(request("/api/auth/csrf").GET().build(), HttpResponse.BodyHandlers.ofString()).body()
        );
        var loginResp = bidder.send(
            request("/api/auth/login")
                .header("Content-Type", "application/json")
                .header(csrf1.get("headerName").asText(), csrf1.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString("{\"account\":\"winner-a\",\"password\":\"Winner123!\"}"))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, loginResp.statusCode());

        JsonNode csrf2 = json.readTree(
            bidder.send(request("/api/auth/csrf").GET().build(), HttpResponse.BodyHandlers.ofString()).body()
        );
        var bidResp = bidder.send(
            request("/api/products/lazy-bid-auction/bids")
                .header("Content-Type", "application/json")
                .header(csrf2.get("headerName").asText(), csrf2.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString("{\"amount\":600}"))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(409, bidResp.statusCode());
        assertEquals("delisted", productRepository.findById("lazy-bid-auction").orElseThrow().getStatus());
    }
}
