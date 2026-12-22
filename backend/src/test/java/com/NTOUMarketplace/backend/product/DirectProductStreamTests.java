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
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import com.NTOUMarketplace.backend.order.SellerShippingSettingsService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
@TestPropertySource(properties = "auction.settlement.enabled=false")
class DirectProductStreamTests extends MongoIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private MongoTemplate mongo;

    @Autowired
    private MemberRepository members;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private DirectProductStreamService directProductStreamService;

    @Autowired
    private SellerShippingSettingsService shippingSettingsService;

    private final ObjectMapper json = new ObjectMapper();

    private record SseFrame(String eventName, String data) {}

    @BeforeEach
    void setUp() {
        mongo.getCollection("products").deleteMany(new Document());
        mongo.getCollection("orders").deleteMany(new Document());
        mongo.getCollection("order_submissions").deleteMany(new Document());
        mongo.getCollection("order_notification_outbox").deleteMany(new Document());
        mongo.getCollection("carts").deleteMany(new Document());
        mongo.getCollection("seller_shipping_settings").deleteMany(new Document());
        if (members.find("direct-seller-stream").isEmpty()) {
            members.create(
                "direct-seller-stream",
                "直購串流賣家",
                encoder.encode("Stream123!"),
                "direct-seller-stream@mail.ntou.edu.tw"
            );
        }
        if (members.find("direct-buyer-stream").isEmpty()) {
            members.create(
                "direct-buyer-stream",
                "直購串流買家",
                encoder.encode("Stream123!"),
                "direct-buyer-stream@mail.ntou.edu.tw"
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

    private JsonNode fetchCsrf(HttpClient client) throws Exception {
        var csrfRes = client.send(request("/api/auth/csrf").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, csrfRes.statusCode());
        return json.readTree(csrfRes.body());
    }

    private void login(HttpClient client, String account, String password) throws Exception {
        JsonNode csrf = fetchCsrf(client);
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

    private HttpResponse<String> checkoutDirectProduct(
            HttpClient client, String productId, int quantity, int unitPrice) throws Exception {
        JsonNode csrf = fetchCsrf(client);
        String body = """
            {
              "groups": [
                {
                  "items": [
                    {
                      "productId": "%s",
                      "quantity": %d,
                      "confirmedUnitPrice": %d
                    }
                  ],
                  "shippingCode": "meet",
                  "confirmedShippingFee": 0,
                  "shippingInfo": {
                    "meetingPlace": "海大圖書館",
                    "meetingTime": "2026-12-20 14:00"
                  }
                }
              ]
            }
            """.formatted(productId, quantity, unitPrice);
        return client.send(
            request("/api/orders")
                .header("Content-Type", "application/json")
                .header("X-Request-Key", UUID.randomUUID().toString())
                .header(csrf.get("headerName").asText(), csrf.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
    }

    private BlockingQueue<SseFrame> startSseReader(HttpResponse<InputStream> streamResp, List<Thread> outThread) {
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
        outThread.add(readerThread);
        return frames;
    }

    @Test
    void streamsInitCheckoutStockEditCancelRestoreAndSoldOutEndedEvents() throws Exception {
        long sellerId = members.find("direct-seller-stream").orElseThrow().id();
        shippingSettingsService.saveFees(sellerId, Map.of("meet", 0));
        String productId = "stream-direct-1";
        mongo.getCollection("products").insertOne(
            new Document("_id", productId)
                .append("sellerId", sellerId)
                .append("type", "direct")
                .append("name", "二手計算機")
                .append("desc", "功能正常")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("price", 500)
                .append("quantity", 5)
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

        List<Thread> threads = new java.util.ArrayList<>();
        BlockingQueue<SseFrame> frames = startSseReader(streamResp, threads);

        try {
            // 1. 連入後應立刻收到 init 事件且不外洩 sellerId
            SseFrame initFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(initFrame, "連入後應收到 init SSE 事件");
            assertEquals("init", initFrame.eventName());
            JsonNode initJson = json.readTree(initFrame.data());
            assertEquals(productId, initJson.get("productId").asText());
            assertEquals(500, initJson.get("price").asInt());
            assertEquals(5, initJson.get("quantity").asInt());
            assertEquals("selling", initJson.get("status").asText());
            assertFalse(initJson.has("sellerId"));
            assertEquals(1, directProductStreamService.subscriberCount(productId));

            // 2. 買家結帳購買 2 件後，訂閱端應收到 stock 事件 (quantity: 3)
            HttpClient buyer = newClient();
            login(buyer, "direct-buyer-stream", "Stream123!");
            var orderRes = checkoutDirectProduct(buyer, productId, 2, 500);
            assertEquals(201, orderRes.statusCode(), orderRes.body());
            JsonNode createdOrders = json.readTree(orderRes.body());
            String orderId = createdOrders.get(0).get("id").asText();

            SseFrame stockAfterCheckout = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(stockAfterCheckout, "結帳扣庫存後應收到 stock SSE 事件");
            assertEquals("stock", stockAfterCheckout.eventName());
            JsonNode stockJson1 = json.readTree(stockAfterCheckout.data());
            assertEquals(3, stockJson1.get("quantity").asInt());
            assertEquals("selling", stockJson1.get("status").asText());
            assertFalse(stockJson1.has("sellerId"));

            // 3. 賣家編輯直購商品 (改名稱、描述、運送方式、標籤、價格 450、數量 4) 後，應收到 stock 事件
            HttpClient seller = newClient();
            login(seller, "direct-seller-stream", "Stream123!");
            JsonNode sellerCsrf = fetchCsrf(seller);
            String editBody = """
                {
                  "name": "二手工程計算機",
                  "desc": "附電池與保護蓋",
                  "shipping": ["校內面交", "郵寄包裹"],
                  "tags": ["電子", "娛樂"],
                  "price": 450,
                  "quantity": 4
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

            SseFrame stockAfterEdit = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(stockAfterEdit, "賣家編輯商品後應收到 stock SSE 事件");
            assertEquals("stock", stockAfterEdit.eventName());
            JsonNode stockJson2 = json.readTree(stockAfterEdit.data());
            assertEquals("二手工程計算機", stockJson2.get("name").asText());
            assertEquals("附電池與保護蓋", stockJson2.get("desc").asText());
            assertEquals(2, stockJson2.get("shipping").size());
            assertEquals(2, stockJson2.get("tags").size());
            assertEquals(450, stockJson2.get("price").asInt());
            assertEquals(4, stockJson2.get("quantity").asInt());
            assertFalse(stockJson2.has("sellerId"));

            // 4. 買家申請取消並由賣家同意，庫存恢復 4 -> 6 並推播 stock 事件
            JsonNode buyerCsrf = fetchCsrf(buyer);
            var cancelReqRes = buyer.send(
                request("/api/orders/" + orderId + "/cancel")
                    .header("Content-Type", "application/json")
                    .header(buyerCsrf.get("headerName").asText(), buyerCsrf.get("token").asText())
                    .POST(HttpRequest.BodyPublishers.ofString("{\"reason\":\"買錯數量\"}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, cancelReqRes.statusCode(), cancelReqRes.body());

            JsonNode approveCsrf = fetchCsrf(seller);
            var approveRes = seller.send(
                request("/api/orders/" + orderId + "/cancel/respond")
                    .header("Content-Type", "application/json")
                    .header(approveCsrf.get("headerName").asText(), approveCsrf.get("token").asText())
                    .POST(HttpRequest.BodyPublishers.ofString("{\"decision\":\"approve\"}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, approveRes.statusCode(), approveRes.body());

            SseFrame stockAfterRestore = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(stockAfterRestore, "同意取消訂單恢復庫存後應收到 stock SSE 事件");
            assertEquals("stock", stockAfterRestore.eventName());
            JsonNode stockJson3 = json.readTree(stockAfterRestore.data());
            assertEquals(6, stockJson3.get("quantity").asInt());
            assertEquals("selling", stockJson3.get("status").asText());

            // 5. 買家結帳購買剩餘全部 6 件，庫存歸零並推播 ended 事件 (status: sold)
            var soldOutOrderRes = checkoutDirectProduct(buyer, productId, 6, 450);
            assertEquals(201, soldOutOrderRes.statusCode(), soldOutOrderRes.body());

            SseFrame endedFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(endedFrame, "庫存歸零後應收到 ended SSE 事件");
            assertEquals("ended", endedFrame.eventName());
            JsonNode endedJson = json.readTree(endedFrame.data());
            assertEquals(0, endedJson.get("quantity").asInt());
            assertEquals("sold", endedJson.get("status").asText());
            assertEquals(0, directProductStreamService.subscriberCount(productId));
        } finally {
            streamResp.body().close();
            for (Thread t : threads) {
                t.join(2000);
            }
        }
    }

    @Test
    void streamsEndedEventWhenSellerDelistsDirectProduct() throws Exception {
        long sellerId = members.find("direct-seller-stream").orElseThrow().id();
        String productId = "stream-direct-delist";
        mongo.getCollection("products").insertOne(
            new Document("_id", productId)
                .append("sellerId", sellerId)
                .append("type", "direct")
                .append("name", "待下架直購商品")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("書籍"))
                .append("status", "selling")
                .append("price", 200)
                .append("quantity", 3)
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

        List<Thread> threads = new java.util.ArrayList<>();
        BlockingQueue<SseFrame> frames = startSseReader(streamResp, threads);

        try {
            SseFrame initFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(initFrame);
            assertEquals("init", initFrame.eventName());

            HttpClient seller = newClient();
            login(seller, "direct-seller-stream", "Stream123!");
            JsonNode csrf = fetchCsrf(seller);
            var delistRes = seller.send(
                request("/api/products/" + productId + "/delist")
                    .header(csrf.get("headerName").asText(), csrf.get("token").asText())
                    .method("PATCH", HttpRequest.BodyPublishers.noBody())
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, delistRes.statusCode(), delistRes.body());

            SseFrame endedFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(endedFrame, "賣家下架後應收到 ended SSE 事件");
            assertEquals("ended", endedFrame.eventName());
            JsonNode endedJson = json.readTree(endedFrame.data());
            assertEquals("delisted", endedJson.get("status").asText());
            assertEquals(0, directProductStreamService.subscriberCount(productId));
        } finally {
            streamResp.body().close();
            for (Thread t : threads) {
                t.join(2000);
            }
        }
    }

    @Test
    void streamsStockEventWithBasicInfoWhenSellerEditsDirectProduct() throws Exception {
        long sellerId = members.find("direct-seller-stream").orElseThrow().id();
        String productId = "stream-direct-edit-info";
        mongo.getCollection("products").insertOne(
            new Document("_id", productId)
                .append("sellerId", sellerId)
                .append("type", "direct")
                .append("name", "舊名稱書包")
                .append("desc", "舊描述")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("服飾"))
                .append("status", "selling")
                .append("price", 500)
                .append("quantity", 3)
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

        List<Thread> threads = new java.util.ArrayList<>();
        BlockingQueue<SseFrame> frames = startSseReader(streamResp, threads);

        try {
            SseFrame initFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(initFrame);
            assertEquals("init", initFrame.eventName());

            HttpClient seller = newClient();
            login(seller, "direct-seller-stream", "Stream123!");
            JsonNode csrf = fetchCsrf(seller);
            String editBody = """
                {
                  "name": "新名稱帆布包",
                  "desc": "九成新無破損",
                  "shipping": ["校內面交", "郵寄包裹"],
                  "tags": ["服飾", "運動"],
                  "price": 420,
                  "quantity": 5
                }
                """;
            var editRes = seller.send(
                request("/api/products/" + productId)
                    .header("Content-Type", "application/json")
                    .header(csrf.get("headerName").asText(), csrf.get("token").asText())
                    .PUT(HttpRequest.BodyPublishers.ofString(editBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, editRes.statusCode(), editRes.body());

            SseFrame stockFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(stockFrame, "賣家編輯直購商品後應收到 stock SSE 事件");
            assertEquals("stock", stockFrame.eventName());
            JsonNode stockJson = json.readTree(stockFrame.data());
            assertEquals("新名稱帆布包", stockJson.get("name").asText());
            assertEquals("九成新無破損", stockJson.get("desc").asText());
            assertEquals(2, stockJson.get("shipping").size());
            assertEquals(2, stockJson.get("tags").size());
            assertEquals(420, stockJson.get("price").asInt());
            assertEquals(5, stockJson.get("quantity").asInt());
            assertFalse(stockJson.has("sellerId"));
        } finally {
            streamResp.body().close();
            for (Thread t : threads) {
                t.join(2000);
            }
        }
    }
}
