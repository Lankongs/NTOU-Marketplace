package com.NTOUMarketplace.backend.product;

import com.NTOUMarketplace.backend.order.Order;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductDeletionServiceTest {

    @Mock
    private MongoTemplate mongoTemplate;
    @Mock
    private ProductCatalogStreamService catalogStreamService;
    @Mock
    private DirectProductStreamService directStreamService;
    @Mock
    private AuctionStreamService auctionStreamService;

    private ProductDeletionService deletionService;

    @BeforeEach
    void setUp() {
        deletionService = new ProductDeletionService(
            mongoTemplate,
            catalogStreamService,
            directStreamService,
            auctionStreamService
        );
    }

    private Product buildDirectProduct(String id, Long sellerId, String status, int quantity) {
        Product product = Product.createDirect(
            sellerId, "測試商品", "描述", List.of("面交"), null, List.of("書籍"), 100, quantity
        );
        ReflectionTestUtils.setField(product, "id", id);
        ReflectionTestUtils.setField(product, "status", status);
        return product;
    }

    @Test
    void deleteDelistedProductWithoutActiveOrdersSucceedsAndBroadcasts() {
        Product product = buildDirectProduct("p1", 10L, "delisted", 2);
        when(mongoTemplate.findById("p1", Product.class)).thenReturn(product);
        when(mongoTemplate.exists(any(Query.class), eq(Order.class))).thenReturn(false);
        when(mongoTemplate.exists(any(Query.class), eq(AuctionAward.class))).thenReturn(false);
        when(mongoTemplate.findAndRemove(any(Query.class), eq(Product.class))).thenReturn(product);

        deletionService.deleteProduct("p1", 10L);

        verify(catalogStreamService).broadcastRemove(product);
        verify(directStreamService).broadcastEnded(product);
        verify(auctionStreamService, never()).broadcastEnded(any());
    }

    @Test
    void deleteSoldProductWhenAllOrdersCompletedOrCancelledSucceedsAndBroadcasts() {
        Product product = buildDirectProduct("p2", 10L, "sold", 0);
        when(mongoTemplate.findById("p2", Product.class)).thenReturn(product);
        when(mongoTemplate.exists(any(Query.class), eq(Order.class))).thenReturn(false);
        when(mongoTemplate.exists(any(Query.class), eq(AuctionAward.class))).thenReturn(false);
        when(mongoTemplate.findAndRemove(any(Query.class), eq(Product.class))).thenReturn(product);

        deletionService.deleteProduct("p2", 10L);

        verify(catalogStreamService).broadcastRemove(product);
        verify(directStreamService).broadcastEnded(product);
    }

    @Test
    void deleteSoldProductWithProcessingOrderThrowsConflict() {
        Product product = buildDirectProduct("p3", 10L, "sold", 0);
        when(mongoTemplate.findById("p3", Product.class)).thenReturn(product);
        when(mongoTemplate.exists(any(Query.class), eq(Order.class))).thenReturn(true);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> deletionService.deleteProduct("p3", 10L)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(mongoTemplate, never()).findAndRemove(any(Query.class), eq(Product.class));
        verify(catalogStreamService, never()).broadcastRemove(any());
    }

    @Test
    void deleteDelistedProductWithProcessingOrderThrowsConflict() {
        Product product = buildDirectProduct("p4", 10L, "delisted", 1);
        when(mongoTemplate.findById("p4", Product.class)).thenReturn(product);
        when(mongoTemplate.exists(any(Query.class), eq(Order.class))).thenReturn(true);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> deletionService.deleteProduct("p4", 10L)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(mongoTemplate, never()).findAndRemove(any(Query.class), eq(Product.class));
    }

    @Test
    void deleteSellingProductThrowsConflict() {
        Product product = buildDirectProduct("p5", 10L, "selling", 3);
        when(mongoTemplate.findById("p5", Product.class)).thenReturn(product);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> deletionService.deleteProduct("p5", 10L)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(mongoTemplate, never()).findAndRemove(any(Query.class), eq(Product.class));
    }

    @Test
    void deleteSoldAuctionWithPendingAwardThrowsConflict() {
        Product product = buildDirectProduct("p6", 10L, "sold", 0);
        ReflectionTestUtils.setField(product, "type", "auction");
        when(mongoTemplate.findById("p6", Product.class)).thenReturn(product);
        when(mongoTemplate.exists(any(Query.class), eq(Order.class))).thenReturn(false);
        when(mongoTemplate.exists(any(Query.class), eq(AuctionAward.class))).thenReturn(true);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> deletionService.deleteProduct("p6", 10L)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(mongoTemplate, never()).findAndRemove(any(Query.class), eq(Product.class));
    }

    @Test
    void deleteSoldAuctionWhenAlreadyOrderedAndCompletedSucceeds() {
        Product product = buildDirectProduct("p6b", 10L, "sold", 0);
        ReflectionTestUtils.setField(product, "type", "auction");
        ReflectionTestUtils.setField(product, "auctionOrdered", true);
        when(mongoTemplate.findById("p6b", Product.class)).thenReturn(product);
        when(mongoTemplate.exists(any(Query.class), eq(Order.class))).thenReturn(false);
        when(mongoTemplate.findAndRemove(any(Query.class), eq(Product.class))).thenReturn(product);

        deletionService.deleteProduct("p6b", 10L);

        verify(mongoTemplate, never()).exists(any(Query.class), eq(AuctionAward.class));
        verify(catalogStreamService).broadcastRemove(product);
        verify(auctionStreamService).broadcastEnded(product);
    }

    @Test
    void deleteByNonOwnerThrowsForbidden() {
        Product product = buildDirectProduct("p7", 10L, "delisted", 1);
        when(mongoTemplate.findById("p7", Product.class)).thenReturn(product);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> deletionService.deleteProduct("p7", 99L)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void deleteMissingProductThrowsNotFound() {
        when(mongoTemplate.findById("missing", Product.class)).thenReturn(null);

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> deletionService.deleteProduct("missing", 10L)
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }
}
