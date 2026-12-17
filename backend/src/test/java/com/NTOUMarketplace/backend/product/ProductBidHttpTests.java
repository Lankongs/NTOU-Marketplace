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
import java.util.List;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import com.NTOUMarketplace.backend.MongoIntegrationTest;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.notification.NotificationType;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
class ProductBidHttpTests extends MongoIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private MongoTemplate mongo;

    @Autowired
    private MemberRepository members;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private NotificationService notifications;

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mongo.getCollection("products").deleteMany(new Document());
        mongo.getCollection("notifications").deleteMany(new Document());
        ensureMember("bidder-a", "買家甲", "BuyerA123!");
        ensureMember("bidder-b", "買家乙", "BuyerB123!");
        ensureMember("bidder-c", "買家丙", "BuyerC123!");
    }

    private void ensureMember(String account, String displayName, String password) {
        if (members.find(account).isEmpty()) {
            members.create(account, displayName, encoder.encode(password), account + "@mail.ntou.edu.tw");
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

    private JsonNode csrf(HttpClient client) throws Exception {
        var res = client.send(request("/api/auth/csrf").GET().build(), HttpResponse.BodyHandlers.ofString());
        return json.readTree(res.body());
    }

    private HttpResponse<String> postBid(HttpClient client, String productId, int amount, JsonNode csrf)
            throws Exception {
        var builder = request("/api/products/" + productId + "/bids")
            .header("Content-Type", "application/json");
        if (csrf != null) {
            builder.header(csrf.get("headerName").asText(), csrf.get("token").asText());
        }
        return client.send(
            builder.POST(HttpRequest.BodyPublishers.ofString("{\"amount\":" + amount + "}")).build(),
            HttpResponse.BodyHandlers.ofString()
        );
    }

    private HttpClient loggedInClient(String account, String password) throws Exception {
        HttpClient client = newClient();
        JsonNode token = csrf(client);
        String body = "{\"account\":\"" + account + "\",\"password\":\"" + password + "\"}";
        var res = client.send(
            request("/api/auth/login")
                .header("Content-Type", "application/json")
                .header(token.get("headerName").asText(), token.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, res.statusCode(), res.body());
        return client;
    }

    @Test
    void verifiesBidFlowSecurityRulesNotificationsAndRestrictedWindow() throws Exception {
        long sellerId = members.find("demo").orElseThrow().id();
        long bidderAId = members.find("bidder-a").orElseThrow().id();
        long bidderBId = members.find("bidder-b").orElseThrow().id();

        mongo.getCollection("products").insertMany(List.of(
            new Document("_id", "bid-auction-open")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "競標螢幕")
                .append("desc", "27 吋螢幕")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("startPrice", 1000)
                .append("currentPrice", 1000)
                .append("bidIncrement", 50)
                .append("restrictedMinutes", 5)
                .append("bidCount", 0)
                .append("participantIds", List.of())
                .append("endTime", Instant.now().plus(Duration.ofHours(2))),

            new Document("_id", "bid-auction-restricted")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "壓哨競標耳機")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("startPrice", 500)
                .append("currentPrice", 600)
                .append("bidIncrement", 50)
                .append("restrictedMinutes", 10)
                .append("highestBidderId", bidderBId)
                .append("bidCount", 2)
                .append("participantIds", List.of(bidderAId, bidderBId))
                .append("endTime", Instant.now().plus(Duration.ofMinutes(3))),

            new Document("_id", "bid-auction-expired")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "已逾期競標")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("startPrice", 500)
                .append("currentPrice", 500)
                .append("bidIncrement", 50)
                .append("endTime", Instant.now().minus(Duration.ofMinutes(1))),

            new Document("_id", "bid-direct-product")
                .append("sellerId", sellerId)
                .append("type", "direct")
                .append("name", "直購滑鼠")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("price", 300)
                .append("quantity", 2)
        ));

        // 1. 未登入帶 CSRF 回傳 401
        HttpClient guest = newClient();
        assertEquals(401, postBid(guest, "bid-auction-open", 1050, csrf(guest)).statusCode());

        // 2. 已登入未帶 CSRF 回傳 403
        HttpClient clientA = loggedInClient("bidder-a", "BuyerA123!");
        assertEquals(403, postBid(clientA, "bid-auction-open", 1050, null).statusCode());

        JsonNode csrfA = csrf(clientA);

        // 3. 選項 1 規則：第一標出起標價 1000（低於 1000 + 50）回傳 400
        assertEquals(400, postBid(clientA, "bid-auction-open", 1000, csrfA).statusCode());

        // 4. 買家甲成功出價 1050，驗證回傳欄位與賣家收到 BID_PLACED 通知
        var bidAResp = postBid(clientA, "bid-auction-open", 1050, csrfA);
        assertEquals(200, bidAResp.statusCode(), bidAResp.body());
        JsonNode bidAJson = json.readTree(bidAResp.body());
        assertEquals(1050, bidAJson.get("currentPrice").asInt());
        assertEquals(1, bidAJson.get("bidCount").asInt());
        assertTrue(bidAJson.get("hasParticipated").asBoolean());
        assertTrue(bidAJson.get("isHighestBidder").asBoolean());
        assertFalse(bidAJson.has("highestBidderId"));
        assertFalse(bidAJson.has("participantIds"));

        var sellerNotifs = notifications.getNotifications(sellerId);
        assertEquals(1, sellerNotifs.size());
        assertEquals(NotificationType.BID_PLACED.name(), sellerNotifs.get(0).getType());
        assertEquals("bid-auction-open", sellerNotifs.get(0).getTargetId());

        // 5. 買家甲已是最高出價者，不可連續加價（409）
        assertEquals(409, postBid(clientA, "bid-auction-open", 1100, csrfA).statusCode());

        // 6. 賣家不可對自己的商品出價（403）
        HttpClient sellerClient = loggedInClient("demo", "Campus123!");
        assertEquals(403, postBid(sellerClient, "bid-auction-open", 1200, csrf(sellerClient)).statusCode());

        // 7. 買家乙出價 1150 反超成功（200）
        HttpClient clientB = loggedInClient("bidder-b", "BuyerB123!");
        JsonNode csrfB = csrf(clientB);
        var bidBResp = postBid(clientB, "bid-auction-open", 1150, csrfB);
        assertEquals(200, bidBResp.statusCode(), bidBResp.body());
        assertEquals(1150, json.readTree(bidBResp.body()).get("currentPrice").asInt());
        assertEquals(2, json.readTree(bidBResp.body()).get("bidCount").asInt());
        var sellerAfter = notifications.getNotifications(sellerId);
        assertEquals(1, sellerAfter.size());
        assertEquals(sellerNotifs.get(0).getId(), sellerAfter.get(0).getId());
        assertEquals("「競標螢幕」有新出價。", sellerAfter.get(0).getContent());
        var overtaken = notifications.getNotifications(bidderAId);
        assertEquals(1, overtaken.size());
        assertEquals("你的出價已被超越", overtaken.get(0).getTitle());
        assertTrue(overtaken.get(0).getContent().contains("NT$ 1,150"));
        assertTrue(notifications.getNotifications(bidderBId).isEmpty());
        notifications.markRead(sellerId, sellerAfter.get(0).getId());
        assertEquals(200, postBid(clientA, "bid-auction-open", 1200, csrfA).statusCode());
        assertEquals(2, notifications.getNotifications(sellerId).size());

        // 8. 壓哨階段：從未出過價的買家丙被拒（409），先前曾出過價的買家甲可反超成功（200）
        HttpClient clientC = loggedInClient("bidder-c", "BuyerC123!");
        assertEquals(200, postBid(clientC, "bid-auction-open", 1250, csrf(clientC)).statusCode());
        for (long id : List.of(bidderAId, bidderBId)) {
            var updates = notifications.getNotifications(id);
            assertEquals(1, updates.size());
            assertTrue(updates.get(0).getContent().contains("NT$ 1,250"));
        }
        assertEquals(overtaken.get(0).getId(), notifications.getNotifications(bidderAId).get(0).getId());
        assertTrue(notifications.getNotifications(members.find("bidder-c").orElseThrow().id()).isEmpty());
        assertEquals(409, postBid(clientC, "bid-auction-restricted", 650, csrf(clientC)).statusCode());
        var restrictedOk = postBid(clientA, "bid-auction-restricted", 650, csrfA);
        assertEquals(200, restrictedOk.statusCode(), restrictedOk.body());
        assertEquals(650, json.readTree(restrictedOk.body()).get("currentPrice").asInt());

        // 9. 已逾期商品與直購商品回傳 409；不存在商品回傳 404
        assertEquals(409, postBid(clientA, "bid-auction-expired", 600, csrfA).statusCode());
        assertEquals(409, postBid(clientA, "bid-direct-product", 400, csrfA).statusCode());
        assertEquals(404, postBid(clientA, "missing-auction", 1000, csrfA).statusCode());
    }
}
