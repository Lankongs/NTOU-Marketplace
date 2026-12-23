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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.NTOUMarketplace.backend.MongoIntegrationTest;
import com.NTOUMarketplace.backend.auth.MemberRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
class ProductEditHttpTests extends MongoIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private MongoTemplate mongo;

    @Autowired
    private MemberRepository members;

    private final ObjectMapper json = new ObjectMapper();
    private CookieManager cookies;
    private HttpClient client;

    @BeforeEach
    void setUp() {
        mongo.getCollection("products").deleteMany(new Document());
        cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        client = HttpClient.newBuilder()
            .cookieHandler(cookies)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + port + path)
        ).timeout(Duration.ofSeconds(15));
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(
            request(path).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
    }

    private HttpResponse<String> put(String path, String body, JsonNode csrf) throws Exception {
        var builder = request(path).header("Content-Type", "application/json");
        if (csrf != null) {
            builder.header(
                csrf.get("headerName").asText(),
                csrf.get("token").asText()
            );
        }
        return client.send(
            builder.PUT(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString()
        );
    }

    private JsonNode csrf() throws Exception {
        return json.readTree(get("/api/auth/csrf").body());
    }

    private void login() throws Exception {
        JsonNode token = csrf();
        String body = """
            {"account":"demo","password":"Campus123!"}
            """;
        var response = client.send(
            request("/api/auth/login")
                .header("Content-Type", "application/json")
                .header(token.get("headerName").asText(), token.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, response.statusCode());
    }

    private String payload(
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer price,
            Integer quantity) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("desc", desc);
        body.put("shipping", shipping);
        if (image != null) {
            body.put("image", image);
        }
        body.put("tags", tags);
        body.put("price", price);
        body.put("quantity", quantity);
        return json.writeValueAsString(body);
    }

    private String auctionPayload(
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer startPrice,
            Integer bidIncrement,
            Instant endTime,
            Integer restrictedMinutes) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("desc", desc);
        body.put("shipping", shipping);
        if (image != null) {
            body.put("image", image);
        }
        body.put("tags", tags);
        if (startPrice != null) body.put("startPrice", startPrice);
        if (bidIncrement != null) body.put("bidIncrement", bidIncrement);
        if (endTime != null) body.put("endTime", endTime.toString());
        if (restrictedMinutes != null) body.put("restrictedMinutes", restrictedMinutes);
        return json.writeValueAsString(body);
    }

    @Test
    void verifiesDirectProductEditHttpFlowAndSecurity() throws Exception {
        long sellerId = members.find("demo").orElseThrow().id();

        mongo.getCollection("products").insertMany(List.of(
            new Document("_id", "edit-direct-selling")
                .append("sellerId", sellerId)
                .append("type", "direct")
                .append("name", "舊名稱耳機")
                .append("desc", "舊描述")
                .append("shipping", List.of("校內面交"))
                .append("image", "/api/products/images/original-img-1")
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("price", 500)
                .append("quantity", 2),

            new Document("_id", "edit-direct-delisted")
                .append("sellerId", sellerId)
                .append("type", "direct")
                .append("name", "下架中鍵盤")
                .append("desc", "")
                .append("shipping", List.of("校內面交"))
                .append("image", "/api/products/images/original-img-2")
                .append("tags", List.of("電子"))
                .append("status", "delisted")
                .append("price", 700)
                .append("quantity", 1),

            new Document("_id", "edit-direct-sold")
                .append("sellerId", sellerId)
                .append("type", "direct")
                .append("name", "已售出滑鼠")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "sold")
                .append("price", 300)
                .append("quantity", 0),

            new Document("_id", "edit-auction")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "競標單車")
                .append("desc", "原競標描述")
                .append("shipping", List.of("校內面交"))
                .append("image", "/api/products/images/auction-orig-1")
                .append("tags", List.of("運動"))
                .append("status", "selling")
                .append("startPrice", 1000)
                .append("currentPrice", 1200)
                .append("bidIncrement", 50)
                .append("restrictedMinutes", 5)
                .append("endTime", Instant.now().plusSeconds(3600))
                .append("bidCount", 2)
                .append("highestBidderId", sellerId + 9),

            new Document("_id", "edit-auction-delisted")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "流標相機")
                .append("desc", "流標前描述")
                .append("shipping", List.of("校內面交"))
                .append("image", "/api/products/images/auction-delisted-orig")
                .append("tags", List.of("電子"))
                .append("status", "delisted")
                .append("startPrice", 2000)
                .append("currentPrice", 2000)
                .append("bidIncrement", 100)
                .append("restrictedMinutes", 0)
                .append("endTime", Instant.now().minusSeconds(600))
                .append("bidCount", 0)
                .append("auctionClosed", true),

            new Document("_id", "edit-auction-sold")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "已結標電腦")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "sold")
                .append("startPrice", 5000)
                .append("currentPrice", 5500)
                .append("bidIncrement", 100)
                .append("endTime", Instant.now().minusSeconds(300)),

            new Document("_id", "edit-auction-expired")
                .append("sellerId", sellerId)
                .append("type", "auction")
                .append("name", "已到期競標")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("運動"))
                .append("status", "selling")
                .append("startPrice", 500)
                .append("currentPrice", 500)
                .append("bidIncrement", 50)
                .append("endTime", Instant.now().minusSeconds(60)),

            new Document("_id", "edit-other-seller")
                .append("sellerId", sellerId + 1)
                .append("type", "direct")
                .append("name", "別人的書")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("娛樂"))
                .append("status", "selling")
                .append("price", 200)
                .append("quantity", 1)
        ));

        String validBody = payload(
            "更新後藍牙耳機",
            "九成新含充電盒",
            List.of("校內面交", "郵寄包裹"),
            "/api/products/images/new-img-99",
            List.of("電子", "娛樂"),
            650,
            4
        );

        // 1. 未登入帶 CSRF 仍回傳 401
        JsonNode anonymousCsrf = csrf();
        assertEquals(
            401,
            put("/api/products/edit-direct-selling", validBody, anonymousCsrf).statusCode()
        );

        // 2. 登入後未帶 CSRF 回傳 403
        login();
        assertEquals(
            403,
            put("/api/products/edit-direct-selling", validBody, null).statusCode()
        );

        JsonNode token = csrf();

        // 3. 賣家成功更新販售中直購商品（含標籤、運送方式與圖片）
        var updatedResp = put("/api/products/edit-direct-selling", validBody, token);
        assertEquals(200, updatedResp.statusCode(), updatedResp.body());
        JsonNode updated = json.readTree(updatedResp.body());
        assertEquals("更新後藍牙耳機", updated.get("name").asText());
        assertEquals("九成新含充電盒", updated.get("desc").asText());
        assertEquals(650, updated.get("price").asInt());
        assertEquals(4, updated.get("quantity").asInt());
        assertEquals("/api/products/images/new-img-99", updated.get("image").asText());
        assertEquals("selling", updated.get("status").asText());
        assertEquals(2, updated.get("tags").size());
        assertEquals("電子", updated.get("tags").get(0).asText());
        assertEquals("娛樂", updated.get("tags").get(1).asText());

        // 4. 更新已下架直購商品且未傳 image 時保留原圖
        String keepImageBody = payload(
            "更新後機械鍵盤",
            "重新整理後再上架",
            List.of("超商取貨 (7-11 / 全家)"),
            null,
            List.of("電子", "運動"),
            990,
            2
        );
        var delistedResp = put("/api/products/edit-direct-delisted", keepImageBody, token);
        assertEquals(200, delistedResp.statusCode(), delistedResp.body());
        JsonNode delistedUpdated = json.readTree(delistedResp.body());
        assertEquals("更新後機械鍵盤", delistedUpdated.get("name").asText());
        assertEquals("/api/products/images/original-img-2", delistedUpdated.get("image").asText());
        assertEquals("delisted", delistedUpdated.get("status").asText());

        // 5. 無效欄位（缺標籤、負價格、0 庫存、不合法圖片路徑）回傳 400
        assertEquals(400, put("/api/products/edit-direct-selling",
            payload("有效名稱", "", List.of("校內面交"), null, List.of(), 100, 1), token).statusCode());
        assertEquals(400, put("/api/products/edit-direct-selling",
            payload("有效名稱", "", List.of("校內面交"), null, List.of("電子"), -1, 1), token).statusCode());
        assertEquals(400, put("/api/products/edit-direct-selling",
            payload("有效名稱", "", List.of("校內面交"), null, List.of("電子"), 100, 0), token).statusCode());
        assertEquals(400, put("/api/products/edit-direct-selling",
            payload("有效名稱", "", List.of("校內面交"), "https://evil.example/a.png", List.of("電子"), 100, 1), token).statusCode());

        // 6. 他人商品回傳 403
        assertEquals(
            403,
            put("/api/products/edit-other-seller", validBody, token).statusCode()
        );

        // 7. 已售出商品與已結束競標商品回傳 409
        assertEquals(
            409,
            put("/api/products/edit-direct-sold", validBody, token).statusCode()
        );
        assertEquals(
            409,
            put("/api/products/edit-auction-sold", validBody, token).statusCode()
        );
        assertEquals(
            409,
            put("/api/products/edit-auction-expired", validBody, token).statusCode()
        );

        // 8. 競標中商品僅可更新基本資訊，價格/增額/時間/倒數限制皆不可被修改
        Instant attemptedEndTime = Instant.now().plusSeconds(7200);
        String activeAuctionEditBody = auctionPayload(
            "更新後競標單車",
            "九五成新",
            List.of("校內面交", "郵寄包裹"),
            "/api/products/images/auction-new-1",
            List.of("運動", "娛樂"),
            9999,
            500,
            attemptedEndTime,
            30
        );
        var activeAuctionResp = put("/api/products/edit-auction", activeAuctionEditBody, token);
        assertEquals(200, activeAuctionResp.statusCode(), activeAuctionResp.body());
        JsonNode activeAuctionUpdated = json.readTree(activeAuctionResp.body());
        assertEquals("更新後競標單車", activeAuctionUpdated.get("name").asText());
        assertEquals("九五成新", activeAuctionUpdated.get("desc").asText());
        assertEquals("/api/products/images/auction-new-1", activeAuctionUpdated.get("image").asText());
        assertEquals(1000, activeAuctionUpdated.get("startPrice").asInt());
        assertEquals(1200, activeAuctionUpdated.get("currentPrice").asInt());
        assertEquals(50, activeAuctionUpdated.get("bidIncrement").asInt());
        assertEquals(5, activeAuctionUpdated.get("restrictedMinutes").asInt());
        assertEquals(2, activeAuctionUpdated.get("bidCount").asInt());

        // 9. 流標 (delisted) 競標商品可編輯全部欄位並重置競標狀態
        Instant newAuctionEndTime = Instant.now().plusSeconds(5400);
        String delistedAuctionEditBody = auctionPayload(
            "重新設定流標相機",
            "降價重開準備中",
            List.of("校內面交", "超商取貨 (7-11 / 全家)"),
            null,
            List.of("電子"),
            1500,
            100,
            newAuctionEndTime,
            10
        );
        var delistedAuctionResp = put("/api/products/edit-auction-delisted", delistedAuctionEditBody, token);
        assertEquals(200, delistedAuctionResp.statusCode(), delistedAuctionResp.body());
        JsonNode delistedAuctionUpdated = json.readTree(delistedAuctionResp.body());
        assertEquals("重新設定流標相機", delistedAuctionUpdated.get("name").asText());
        assertEquals("/api/products/images/auction-delisted-orig", delistedAuctionUpdated.get("image").asText());
        assertEquals("delisted", delistedAuctionUpdated.get("status").asText());
        assertEquals(1500, delistedAuctionUpdated.get("startPrice").asInt());
        assertEquals(1500, delistedAuctionUpdated.get("currentPrice").asInt());
        assertEquals(100, delistedAuctionUpdated.get("bidIncrement").asInt());
        assertEquals(10, delistedAuctionUpdated.get("restrictedMinutes").asInt());
        assertEquals(0, delistedAuctionUpdated.get("bidCount").asInt());
        assertFalse(delistedAuctionUpdated.get("auctionClosed").asBoolean());

        // 10. 流標競標商品傳入無效競標參數回傳 400
        assertEquals(400, put("/api/products/edit-auction-delisted",
            auctionPayload("流標相機", "", List.of("校內面交"), null, List.of("電子"),
                1500, 100, Instant.now().minusSeconds(60), 0), token).statusCode());
        assertEquals(400, put("/api/products/edit-auction-delisted",
            auctionPayload("流標相機", "", List.of("校內面交"), null, List.of("電子"),
                1500, 0, Instant.now().plusSeconds(3600), 0), token).statusCode());

        // 11. 不存在商品回傳 404
        assertEquals(
            404,
            put("/api/products/not-existing-id", validBody, token).statusCode()
        );
    }
}
