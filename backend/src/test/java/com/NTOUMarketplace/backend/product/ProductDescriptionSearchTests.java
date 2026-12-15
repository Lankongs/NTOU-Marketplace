package com.NTOUMarketplace.backend.product;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.NTOUMarketplace.backend.MongoIntegrationTest;

@SpringBootTest
class ProductDescriptionSearchTests extends MongoIntegrationTest {

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private ProductQueryRepository queryRepository;

    @BeforeEach
    void createProducts() {
        mongoTemplate.getCollection("products").deleteMany(new Document());
        mongoTemplate.getCollection("products").insertMany(List.of(
            new Document("_id", "search-name")
                .append("type", "direct")
                .append("name", "防水水壺")
                .append("desc", "適合每日使用")
                .append("price", 120)
                .append("tags", List.of("生活"))
                .append("status", "selling"),
            new Document("_id", "search-description")
                .append("type", "direct")
                .append("name", "登山背包")
                .append("desc", "防水材質，適合通勤")
                .append("price", 450)
                .append("tags", List.of("生活"))
                .append("status", "selling"),
            new Document("_id", "search-sold")
                .append("type", "auction")
                .append("name", "藍牙耳機")
                .append("desc", "USB-C 充電，具備降噪功能")
                .append("startPrice", 800)
                .append("tags", List.of("電子"))
                .append("status", "sold"),
            new Document("_id", "search-delisted")
                .append("type", "direct")
                .append("name", "透明雨傘")
                .append("desc", "防水塗層")
                .append("price", 200)
                .append("tags", List.of("生活"))
                .append("status", "delisted")
        ));
    }

    @Test
    void searchesNameOrDescriptionAndExcludesDelistedProducts() {
        assertNames(
            List.of("防水水壺", "登山背包"),
            queryRepository.search("防水", null, null, "price_asc", null)
        );
    }

    @Test
    void descriptionSearchCanCombineWithCategoryTypeAndStatus() {
        assertNames(
            List.of("登山背包"),
            queryRepository.search("材質", "direct", "生活", null, "selling")
        );
        assertNames(
            List.of("藍牙耳機"),
            queryRepository.search("usb-c", null, null, null, "sold")
        );
        assertNames(
            List.of(),
            queryRepository.search("USB-C", null, null, null, "selling")
        );
    }

    @Test
    void treatsRegexSpecialCharactersLiterallyAndSupportsEmptyResults() {
        assertNames(List.of(), queryRepository.search(".*", null, null, null, null));
        assertNames(List.of(), queryRepository.search("不存在", null, null, null, null));
    }

    private void assertNames(List<String> expected, List<Product> actual) {
        assertEquals(expected, actual.stream().map(Product::getName).toList());
    }
}
