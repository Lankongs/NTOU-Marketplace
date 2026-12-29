package com.NTOUMarketplace.backend.product;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductGalleryTests {
    private final MongoTemplate db = mock(MongoTemplate.class);
    private final ProductImageService images = new ProductImageService(db);
    private final ProductService service = new ProductService(mock(ProductRepository.class),
            mock(ProductQueryRepository.class), db, images, null);
    private static final String ROOT = "/api/products/images/";

    @Test void legacyProductAndFourExtras() {
        var product = new Product();
        assertEquals(List.of(), product.getAdditionalImages());
        assertTrue(service.validateAdditionalImages(ROOT + "c", null).isEmpty());
        assertTrue(service.validateAdditionalImages(ROOT + "c", List.of()).isEmpty());
        var paths = List.of(ROOT + "1", ROOT + "2", ROOT + "3", ROOT + "4");
        assertThrows(ResponseStatusException.class, () -> service.validateAdditionalImages(ROOT + "c", paths));
        when(db.exists(any(Query.class), eq(ProductImage.class))).thenReturn(true);
        assertThrows(ResponseStatusException.class,
                () -> service.validateAdditionalImages(ROOT + "c", java.util.Arrays.asList((String) null)));
        product.withAdditionalImages(service.validateAdditionalImages(ROOT + "c", paths));
        assertEquals(paths, product.getAdditionalImages());
        for (var invalid : List.of(List.of(ROOT+"1", ROOT+"2", ROOT+"3", ROOT+"4", ROOT+"5"),
                List.of(ROOT+"c"), List.of(ROOT+"1", ROOT+"1"), List.of("/api/messages/private"))) {
            assertThrows(ResponseStatusException.class, () -> service.validateAdditionalImages(ROOT + "c", invalid));
        }
        assertThrows(ResponseStatusException.class, () -> service.validateAdditionalImages("", paths));
    }

    @Test void referencedImagesSurviveCleanup() {
        for (var field : List.of("image", "additionalImages", "items.image", "snapshot.image", "snapshot.additionalImages")) {
            reset(db);
            when(db.exists(any(Query.class), any(Class.class))).thenAnswer(call ->
                    call.getArgument(0, Query.class).getQueryObject().toJson().contains("\"" + field + "\""));
            when(db.exists(any(Query.class), anyString())).thenAnswer(call ->
                    call.getArgument(0, Query.class).getQueryObject().toJson().contains("\"" + field + "\""));
            assertFalse(images.deleteIfUnused(ROOT + "a"), field);
            verify(db, never()).remove(any(Query.class), eq(ProductImage.class));
        }
    }
}
