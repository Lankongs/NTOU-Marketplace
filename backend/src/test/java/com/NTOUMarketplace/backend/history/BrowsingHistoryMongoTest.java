package com.NTOUMarketplace.backend.history;

import com.NTOUMarketplace.backend.MongoIntegrationTest;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class BrowsingHistoryMongoTest extends MongoIntegrationTest {
    @Autowired MongoTemplate mongo;
    @Autowired BrowsingHistoryService history;

    @Test void keepsLatestDistinctProductsAndClearsOnlyCurrentMember() {
        var products = mongo.getCollection("products");
        for (int i = 0; i <= 30; i++) {
            products.insertOne(new Document("_id", "item" + i).append("status", "selling"));
            history.recordView(1, "item" + i);
        }
        history.recordView(1, "item1");
        history.recordView(2, "item1");
        history.recordView(1, "missing");
        var ids = history.list(1).stream().map(p -> p.id()).toList();
        assertEquals(30, ids.size());
        assertEquals(List.of("item1", "item30"), ids.subList(0, 2));
        assertFalse(ids.contains("item0"));
        assertEquals(30, ids.stream().distinct().count());
        products.updateOne(new Document("_id", "item30"), new Document("$set", new Document("status", "delisted")));
        products.deleteOne(new Document("_id", "item29"));
        assertEquals(28, history.list(1).size());
        history.clear(1);
        assertTrue(history.list(1).isEmpty());
        assertEquals(1, history.list(2).size());
    }
}
