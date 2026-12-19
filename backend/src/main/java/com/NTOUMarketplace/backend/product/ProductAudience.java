package com.NTOUMarketplace.backend.product;

import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import com.NTOUMarketplace.backend.tracking.ProductFollow;

final class ProductAudience {
    private ProductAudience() {}

    static Set<Long> followers(MongoTemplate db, String productId) {
        var ids = new LinkedHashSet<Long>();
        var query = Query.query(Criteria.where("productId").is(productId));
        for (var follow : db.find(query, ProductFollow.class)) {
            if (follow.memberId() > 0) ids.add(follow.memberId());
        }
        return ids;
    }
}
