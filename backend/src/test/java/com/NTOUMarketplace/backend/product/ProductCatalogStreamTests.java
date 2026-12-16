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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.NTOUMarketplace.backend.MongoIntegrationTest;
import com.NTOUMarketplace.backend.auth.MemberRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
@TestPropertySource(properties = "auction.settlement.enabled=false")
class ProductCatalogStreamTests extends MongoIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private MongoTemplate mongo;

    @Autowired
    private MemberRepository members;

    @Autowired
    private ProductCatalogStreamService catalogStreamService;

    private final ObjectMapper json = new ObjectMapper();

    private record SseFrame(String eventName, String data) {}

    @BeforeEach
    void setUp() {
        mongo.getCollection("products").deleteMany(new Document());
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

    private void loginDemo(HttpClient client) throws Exception {
        JsonNode csrf = fetchCsrf(client);
        var res = client.send(
            request("/api/auth/login")
                .header("Content-Type", "application/json")
                .header(csrf.get("headerName").asText(), csrf.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString("{\"account\":\"demo\",\"password\":\"Campus123!\"}"))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, res.statusCode());
    }

    @Test
    void streamsInitUpsertAndRemoveEventsForCatalogUpdates() throws Exception {
        long sellerId = members.find("demo").orElseThrow().id();
        String productId = "catalog-stream-1";
        mongo.getCollection("products").insertOne(
            new Document("_id", productId)
                .append("sellerId", sellerId)
                .append("type", "direct")
                .append("name", "舊滑鼠")
                .append("desc", "堪用")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("price", 300)
                .append("quantity", 2)
        );

        HttpClient subscriber = newClient();
        HttpResponse<InputStream> streamResp = subscriber.send(
            request("/api/products/stream").GET().build(),
            HttpResponse.BodyHandlers.ofInputStream()
        );
        assertEquals(200, streamResp.statusCode());
        assertTrue(streamResp.headers().firstValue("Content-Type").orElse("").contains("text/event-stream"));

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
            }
        });
        readerThread.setDaemon(true);
        readerThread.start();

        try {
            SseFrame initFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(initFrame, "連入 /api/products/stream 應收到 init 事件");
            assertEquals("init", initFrame.eventName());
            assertTrue(catalogStreamService.subscriberCount() >= 1);

            HttpClient seller = newClient();
            loginDemo(seller);
            JsonNode csrf = fetchCsrf(seller);
            String editBody = """
                {
                  "name": "全新無線滑鼠",
                  "desc": "降價出售",
                  "shipping": ["校內面交"],
                  "tags": ["電子"],
                  "price": 250,
                  "quantity": 3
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

            SseFrame upsertFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(upsertFrame, "編輯商品後應收到 upsert 事件");
            assertEquals("upsert", upsertFrame.eventName());
            JsonNode upsertJson = json.readTree(upsertFrame.data());
            assertEquals("upsert", upsertJson.get("action").asText());
            assertEquals(productId, upsertJson.get("productId").asText());
            assertEquals("全新無線滑鼠", upsertJson.get("product").get("name").asText());
            assertEquals(250, upsertJson.get("product").get("price").asInt());
            assertFalse(upsertJson.get("product").has("sellerId"));

            var delistRes = seller.send(
                request("/api/products/" + productId + "/delist")
                    .header(csrf.get("headerName").asText(), csrf.get("token").asText())
                    .method("PATCH", HttpRequest.BodyPublishers.noBody())
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, delistRes.statusCode(), delistRes.body());

            SseFrame removeFrame = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(removeFrame, "下架商品後應收到 remove 事件");
            assertEquals("remove", removeFrame.eventName());
            JsonNode removeJson = json.readTree(removeFrame.data());
            assertEquals("remove", removeJson.get("action").asText());
            assertEquals(productId, removeJson.get("productId").asText());
        } finally {
            streamResp.body().close();
            readerThread.join(2000);
        }
    }
}
