package com.NTOUMarketplace.backend.history;

import com.NTOUMarketplace.backend.product.ProductRepository;
import com.NTOUMarketplace.backend.product.ProductSummaryView;
import com.mongodb.client.model.UpdateOptions;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

@Service
public class BrowsingHistoryService {
    private static final String COLLECTION = "browsing_history";
    private static final int LIMIT = 30;
    private final MongoTemplate mongo;
    private final ProductRepository products;

    public BrowsingHistoryService(MongoTemplate mongo, ProductRepository products) {
        this.mongo = mongo;
        this.products = products;
    }

    public void recordView(long memberId, String productId) {
        var product = products.findById(productId).orElse(null);
        if (product == null || "delisted".equals(product.getStatus())) return;

        // 每位會員一份文件。一次更新完成去重、置頂與截斷，避免多分頁互相覆蓋。
        var id = new Document("$literal", product.getId());
        var previous = new Document("$ifNull", List.of("$ids", List.of()));
        var others = new Document("$filter", new Document("input", previous)
                .append("cond", new Document("$ne", List.of("$$this", id))));
        var recent = new Document("$concatArrays", List.of(List.of(id), others));
        var ids = new Document("$slice", List.of(recent, LIMIT));
        mongo.getCollection(COLLECTION).updateOne(new Document("_id", memberId),
                List.of(new Document("$set", new Document("ids", ids))), new UpdateOptions().upsert(true));
    }

    public List<ProductSummaryView> list(long memberId) {
        var doc = mongo.getCollection(COLLECTION).find(new Document("_id", memberId)).first();
        if (doc == null) return List.of();
        var ids = doc.getList("ids", String.class);
        var visible = new HashMap<String, ProductSummaryView>();
        for (var product : products.findAllById(ids)) {
            if (!"delisted".equals(product.getStatus())) {
                visible.put(product.getId(), ProductSummaryView.from(product));
            }
        }
        return ids.stream().map(visible::get).filter(Objects::nonNull).toList();
    }

    public void clear(long memberId) {
        mongo.getCollection(COLLECTION).deleteOne(new Document("_id", memberId));
    }
}
