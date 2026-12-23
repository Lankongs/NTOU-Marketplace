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
import org.springframework.test.context.ActiveProfiles;

import com.NTOUMarketplace.backend.MongoIntegrationTest;
import com.NTOUMarketplace.backend.auth.MemberRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
class ProductDetailHttpTests extends MongoIntegrationTest {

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

    private void loginDemo() throws Exception {
        JsonNode token = json.readTree(get("/api/auth/csrf").body());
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

    @Test
    void verifiesSummaryListAndSingleProductDetailAccess() throws Exception {
        long demoSellerId = members.find("demo").orElseThrow().id();
        String longDesc = "海大二手商品詳細介紹".repeat(20); // 200 字

        mongo.getCollection("products").insertMany(List.of(
            new Document("_id", "detail-auction-selling")
                .append("sellerId", demoSellerId)
                .append("type", "auction")
                .append("name", "競標降噪耳機")
                .append("desc", longDesc)
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "selling")
                .append("startPrice", 1000)
                .append("currentPrice", 1200)
                .append("bidIncrement", 50)
                .append("restrictedMinutes", 5)
                .append("endTime", Instant.now().plus(Duration.ofHours(2))),

            new Document("_id", "detail-direct-sold")
                .append("sellerId", demoSellerId)
                .append("type", "direct")
                .append("name", "已售出計算機")
                .append("desc", "功能正常")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("電子"))
                .append("status", "sold")
                .append("price", 300)
                .append("quantity", 0),

            new Document("_id", "detail-own-delisted")
                .append("sellerId", demoSellerId)
                .append("type", "direct")
                .append("name", "賣家自已下架的商品")
                .append("desc", "暫時下架")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("服飾"))
                .append("status", "delisted")
                .append("price", 400)
                .append("quantity", 1),

            new Document("_id", "detail-other-delisted")
                .append("sellerId", demoSellerId + 99)
                .append("type", "direct")
                .append("name", "其他賣家已下架商品")
                .append("desc", "不可見")
                .append("shipping", List.of("校內面交"))
                .append("tags", List.of("服飾"))
                .append("status", "delisted")
                .append("price", 500)
                .append("quantity", 1)
        ));

        // 1. 未登入呼叫 /api/products/mine 必須仍為 401（不可被 /api/products/* 誤放行）
        assertEquals(401, get("/api/products/mine").statusCode());

        // 2. 公開列表回傳輕量摘要（排除 sellerId / bidIncrement / restrictedMinutes，且長介紹截短）
        var listResp = get("/api/products");
        assertEquals(200, listResp.statusCode());
        JsonNode list = json.readTree(listResp.body());
        JsonNode auctionSummary = null;
        for (JsonNode item : list) {
            if ("detail-auction-selling".equals(item.get("id").asText())) {
                auctionSummary = item;
            }
        }
        assertNotNull(auctionSummary);
        assertFalse(auctionSummary.has("sellerId"));
        assertFalse(auctionSummary.has("bidIncrement"));
        assertFalse(auctionSummary.has("restrictedMinutes"));
        String previewDesc = auctionSummary.get("desc").asText();
        assertTrue(previewDesc.endsWith("…"));
        assertEquals(ProductSummaryView.MAX_DESC_PREVIEW_LENGTH + 1, previewDesc.length());

        // 3. 訪客可查販售中與已售出商品詳情，拿到完整描述、競標規則與 serverTime
        var detailResp = get("/api/products/detail-auction-selling");
        assertEquals(200, detailResp.statusCode(), detailResp.body());
        JsonNode detail = json.readTree(detailResp.body());
        assertEquals(longDesc, detail.get("desc").asText());
        assertEquals(50, detail.get("bidIncrement").asInt());
        assertEquals(5, detail.get("restrictedMinutes").asInt());
        assertFalse(detail.has("sellerId"));
        assertNotNull(Instant.parse(detail.get("serverTime").asText()));

        assertEquals(200, get("/api/products/detail-direct-sold").statusCode());

        // 4. 訪客查已下架或不存在商品皆回傳 404
        assertEquals(404, get("/api/products/detail-own-delisted").statusCode());
        assertEquals(404, get("/api/products/detail-other-delisted").statusCode());
        assertEquals(404, get("/api/products/missing-product-id").statusCode());

        // 5. 登入後賣家本人可查自己已下架商品（200），但查別人的已下架商品仍回 404
        loginDemo();
        var ownDelistedResp = get("/api/products/detail-own-delisted");
        assertEquals(200, ownDelistedResp.statusCode(), ownDelistedResp.body());
        assertEquals("delisted", json.readTree(ownDelistedResp.body()).get("status").asText());
        assertEquals(404, get("/api/products/detail-other-delisted").statusCode());
    }
}
