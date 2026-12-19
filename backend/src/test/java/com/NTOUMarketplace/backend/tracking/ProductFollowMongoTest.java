package com.NTOUMarketplace.backend.tracking;

import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import com.NTOUMarketplace.backend.MongoIntegrationTest;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ProductFollowMongoTest extends MongoIntegrationTest {
    @Autowired ProductFollowService service;
    @Autowired ProductFollowRepository follows;
    @Autowired MongoTemplate mongo;

    @Test void listPreservesOrderAndHidesUnavailableProducts() {
        var now = java.time.Instant.now();
        var collection = mongo.getCollection("products");
        collection.insertOne(new Document("_id", "a").append("status", "sold").append("price", 99));
        collection.insertOne(new Document("_id", "b").append("status", "delisted"));
        try {
            follows.insert(new ProductFollow("3:a", 3, "a", now));
            follows.insert(new ProductFollow("3:b", 3, "b", now.plusSeconds(1)));
            follows.insert(new ProductFollow("3:c", 3, "c", now.plusSeconds(2)));
            assertTrue(service.list(4).isEmpty());
            var items = service.list(3);
            assertEquals(java.util.List.of("c", "b", "a"),
                items.stream().map(ProductFollowService.FollowItem::productId).toList());
            assertNull(items.get(0).product());
            assertEquals("delisted", items.get(1).product().status());
            assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> service.follow(4, "b"));
            assertEquals(99, items.get(2).product().price());
            service.unfollow(3, "c");
            assertEquals(2, service.list(3).size());
        } finally {
            for (String id : java.util.List.of("a", "b", "c")) service.unfollow(3, id);
        }
    }

    @Test void concurrentFollowsPersistOnceAndMembersRemainIsolated() throws Exception {
        mongo.getCollection("products").insertOne(new Document("_id", "tracked-product"));
        var pool = Executors.newFixedThreadPool(8);
        try {
            var tasks = new ArrayList<Callable<Void>>();
            for (int i = 0; i < 16; i++) tasks.add(() -> { service.follow(1L, "tracked-product"); return null; });
            for (var future : pool.invokeAll(tasks)) future.get();
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, follows.count());
        var stored = follows.findById("1:tracked-product").orElseThrow();
        assertEquals(1L, stored.memberId());
        assertEquals("tracked-product", stored.productId());
        assertNotNull(stored.createdAt());
        service.follow(1L, "tracked-product");
        assertEquals(stored.createdAt(), follows.findById(stored.id()).orElseThrow().createdAt());
        // 新的 Service 實例仍能讀到資料，狀態不依賴 Java 記憶體。
        var fresh = new ProductFollowService(follows,
            products);
        assertTrue(fresh.isFollowing(1L, "tracked-product"));
        assertFalse(service.isFollowing(2L, "tracked-product"));
        service.follow(2L, "tracked-product");
        service.unfollow(1L, "tracked-product");
        service.unfollow(1L, "tracked-product");
        assertFalse(service.isFollowing(1L, "tracked-product"));
        assertTrue(service.isFollowing(2L, "tracked-product"));
        mongo.getCollection("products").deleteOne(new Document("_id", "tracked-product"));
        service.unfollow(2L, "tracked-product");
        assertEquals(0, follows.count());
    }

    @Autowired com.NTOUMarketplace.backend.product.ProductRepository products;
}
