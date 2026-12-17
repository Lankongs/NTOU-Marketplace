package com.NTOUMarketplace.backend.product;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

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

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
@TestPropertySource(properties = "auction.settlement.enabled=false")
class AuctionStreamTests extends MongoIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private MongoTemplate mongo;

    @Autowired
    private MemberRepository members;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private AuctionService auctionService;

    @Autowired
    private AuctionStreamService auctionStreamService;

    private final ObjectMapper json = new ObjectMapper();

    private record SseFrame(String eventName, String data) {}

    @BeforeEach
    void setUp() {
        mongo.getCollection("products").deleteMany(new Document());
        mongo.getCollection("notifications").deleteMany(new Document());
        if (members.find("bidder-stream").isEmpty()) {
            members.create(
                "bidder-stream",
                "串流買家",
                encoder.encode("Stream123!"),
                "bidder-stream@mail.ntou.edu.tw"
            );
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

    private void login(HttpClient client, String account, String password) throws Exception {
        var csrfRes = client.send(request("/api/auth/csrf").GET().build(), HttpResponse.BodyHandlers.ofString());
        JsonNode csrf = json.readTree(csrfRes.body());
        String body = "{\"account\":\"" + account + "\",\"password\":\"" + password + "\"}";
        var res = client.send(
            request("/api/auth/login")
                .header("Content-Type", "application/json")
                .header(csrf.get("headerName").asText(), csrf.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, res.statusCode());
    }

    private HttpResponse<String> placeBid(HttpClient client, String productId, int amount) throws Exception {
        var csrfRes = client.send(request("/api/auth/csrf").GET().build(), HttpResponse.BodyHandlers.ofString());
        JsonNode csrf = json.readTree(csrfRes.body());
        return client.send(
            request("/api/products/" + productId + "/bids")
                .header("Content-Type", "application/json")
                .header(csrf.get("headerName").asText(), csrf.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString("{\"amount\":" + amount + "}"))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
    }

    @Test
    void rejectsUnsupportedTypeMissingOrDelistedProductsOnStreamEndpoint() throws Exception {
        long sellerId = members.find("demo").orElseThrow().id();
        mongo.getCollection("products").insertMany(List.of(
            new Document("_id", "stream-unsupported")
                .append("sellerId", sellerId)
                .append("type", "unknown")
                .append("name", "不支援的商品類型")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("書籍"))
                .append("status", "selling")
                .append("price", 300)
                .append("quantity", 2),
            new Document("_id", "stream-delisted")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "已下架競標")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "delisted")
                .append("startPrice", 500)
                .append("currentPrice", 500)
                .append("bidIncrement", 50)
                .append("endTime", Instant.now().plusSeconds(600))
        ));

        HttpClient anon = newClient();

        var unsupportedRes = anon.send(
            request("/api/products/stream-unsupported/stream").GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(409, unsupportedRes.statusCode());

        var missingRes = anon.send(
            request("/api/products/not-found-stream/stream").GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(404, missingRes.statusCode());

        var delistedRes = anon.send(
            request("/api/products/stream-delisted/stream").GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(404, delistedRes.statusCode());
    }

    @Test
    void streamsInitBidAndEndedEventsToAnonymousSubscriberWithoutSensitiveFields() throws Exception {
        long sellerId = members.find("demo").orElseThrow().id();
        String productId = "stream-auction-1";
        mongo.getCollection("products").insertOne(
            new Document("_id", productId)
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "機械鍵盤")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("startPrice", 1000)
                .append("currentPrice", 1000)
                .append("bidIncrement", 100)
                .append("endTime", Instant.now().plusSeconds(600))
                .append("bidCount", 0)
        );

        HttpClient subscriber = newClient();
        HttpResponse<InputStream> streamResp = subscriber.send(
            request("/api/products/" + productId + "/stream")
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofInputStream()
        );
        assertEquals(200, streamResp.statusCode());
        assertTrue(
            streamResp.headers().firstValue("Content-Type").orElse("").contains("text/event-stream"),
            "回應 Content-Type 應為 text/event-stream"
        );

        BlockingQueue<SseFrame> frames = new LinkedBlockingQueue<>();
        Thread readerThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(streamResp.body(), StandardCharsets.UTF_8))) {
                String currentEvent = null;
                StringBuilder dataBuf = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (dataBuf.length() > 0) {
                            frames.offer(new SseFrame(
                                currentEvent != null ? currentEvent : "message",
                                dataBuf.toString()
                            ));
                            currentEvent = null;
                            dataBuf.setLength(0);
                        }
                    } else if (line.startsWith("event:")) {
                        currentEvent = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        if (dataBuf.length() > 0) {
                            dataBuf.append('\n');
                        }
                        dataBuf.append(line.substring(5).trim());
                    }
                }
            } catch (Exception ignored) {
                // 串流結束或測試關閉時正常離開
            }
        });
        readerThread.setDaemon(true);
        readerThread.start();

        try {
            // 1. 連入後應立刻收到 init 事件且不外洩敏感 ID
            SseFrame initFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(initFrame, "連入後應收到 init SSE 事件");
            assertEquals("init", initFrame.eventName());
            JsonNode initJson = json.readTree(initFrame.data());
            assertEquals(productId, initJson.get("productId").asText());
            assertEquals(1000, initJson.get("currentPrice").asInt());
            assertEquals(0, initJson.get("bidCount").asInt());
            assertEquals("selling", initJson.get("status").asText());
            assertFalse(initJson.has("sellerId"));
            assertFalse(initJson.has("highestBidderId"));
            assertFalse(initJson.has("participantIds"));
            assertEquals(1, auctionStreamService.subscriberCount(productId));

            // 2. 買家登入並出價後，訂閱端應即時收到 bid 事件
            HttpClient bidder = newClient();
            login(bidder, "bidder-stream", "Stream123!");
            var bidRes = placeBid(bidder, productId, 1200);
            assertEquals(200, bidRes.statusCode(), bidRes.body());

            SseFrame bidFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(bidFrame, "出價後應收到 bid SSE 事件");
            assertEquals("bid", bidFrame.eventName());
            JsonNode bidJson = json.readTree(bidFrame.data());
            assertEquals(1200, bidJson.get("currentPrice").asInt());
            assertEquals(1, bidJson.get("bidCount").asInt());
            assertEquals("selling", bidJson.get("status").asText());
            assertFalse(bidJson.has("sellerId"));
            assertFalse(bidJson.has("highestBidderId"));
            assertFalse(bidJson.has("participantIds"));

            // 2.5 賣家編輯競標商品基本資訊後，訂閱端應即時收到 updated 事件且不含敏感 ID
            HttpClient seller = newClient();
            login(seller, "demo", "Campus123!");
            var sellerCsrfRes = seller.send(request("/api/auth/csrf").GET().build(), HttpResponse.BodyHandlers.ofString());
            JsonNode sellerCsrf = json.readTree(sellerCsrfRes.body());
            String editBody = """
                {
                  "name": "更新後機械鍵盤",
                  "desc": "青軸九成新",
                  "shipping": ["校內面交", "郵寄包裹"],
                  "tags": ["電子", "娛樂"]
                }
                """;
            var editRes = seller.send(
                request("/api/products/" + productId)
                    .header("Content-Type", "application/json")
                    .header(sellerCsrf.get("headerName").asText(), sellerCsrf.get("token").asText())
                    .PUT(HttpRequest.BodyPublishers.ofString(editBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, editRes.statusCode(), editRes.body());

            SseFrame updatedFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(updatedFrame, "編輯競標商品後應收到 updated SSE 事件");
            assertEquals("updated", updatedFrame.eventName());
            JsonNode updatedJson = json.readTree(updatedFrame.data());
            assertEquals("更新後機械鍵盤", updatedJson.get("name").asText());
            assertEquals("青軸九成新", updatedJson.get("desc").asText());
            assertEquals(2, updatedJson.get("shipping").size());
            assertEquals(2, updatedJson.get("tags").size());
            assertFalse(updatedJson.has("sellerId"));
            assertFalse(updatedJson.has("highestBidderId"));
            assertFalse(updatedJson.has("participantIds"));

            // 3. 到期結標後，訂閱端應即時收到 ended 事件且伺服器端自動移除連線
            mongo.getCollection("products").updateOne(
                new Document("_id", productId),
                new Document("$set", new Document("endTime", Instant.now().minusSeconds(5)))
            );
            int settled = auctionService.settleExpiredAuctions();
            assertEquals(1, settled);

            SseFrame endedFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(endedFrame, "結標後應收到 ended SSE 事件");
            assertEquals("ended", endedFrame.eventName());
            JsonNode endedJson = json.readTree(endedFrame.data());
            assertEquals(1200, endedJson.get("currentPrice").asInt());
            assertEquals("sold", endedJson.get("status").asText());
            assertEquals(0, auctionStreamService.subscriberCount(productId));
        } finally {
            streamResp.body().close();
            readerThread.join(2000);
        }
    }
}
