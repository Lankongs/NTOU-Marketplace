package com.NTOUMarketplace.backend.product;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProductDetailViewTests {
    @Test
    void ownershipIsOnlyTrueForTheCurrentSeller() {
        Product product = Product.createDirect(1L, "商品", "描述", List.of(), null, List.of(), 100, 1);
        Instant now = Instant.EPOCH;

        assertTrue(ProductDetailView.from(product, 1L, now).ownedByRequester());
        assertFalse(ProductDetailView.from(product, 2L, now).ownedByRequester());
        assertFalse(ProductDetailView.from(product, null, now).ownedByRequester());
    }
}
