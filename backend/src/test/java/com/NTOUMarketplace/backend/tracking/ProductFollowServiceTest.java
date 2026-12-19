package com.NTOUMarketplace.backend.tracking;

import com.NTOUMarketplace.backend.product.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductFollowServiceTest {
    ProductFollowRepository follows;
    ProductRepository products;
    ProductFollowService service;

    @BeforeEach void setup() {
        follows = mock(ProductFollowRepository.class);
        products = mock(ProductRepository.class);
        service = new ProductFollowService(follows, products);
    }

    @Test void rejectsMissingProductWithoutWriting() {
        assertEquals(404, assertThrows(ResponseStatusException.class,
            () -> service.follow(1L, "missing")).getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> service.isFollowing(1L, "missing"));
        verifyNoInteractions(follows);
    }

    @Test void readsOnlyCurrentMembersRelationship() {
        when(products.existsById("p")).thenReturn(true);
        when(follows.existsById("1:p")).thenReturn(true);
        assertTrue(service.isFollowing(1L, "p"));
        assertFalse(service.isFollowing(2L, "p"));
    }

    @Test void repeatedFollowIsSuccessfulButDatabaseErrorsAreNotHidden() {
        when(products.findById("p")).thenReturn(java.util.Optional.of(new com.NTOUMarketplace.backend.product.Product()));
        when(follows.insert(any(ProductFollow.class))).thenThrow(new DuplicateKeyException("duplicate"));
        assertDoesNotThrow(() -> service.follow(1L, "p"));
        when(follows.insert(any(ProductFollow.class))).thenThrow(new IllegalStateException("offline"));
        assertThrows(IllegalStateException.class, () -> service.follow(1L, "p"));
    }

    @Test void canRemoveOwnRelationshipEvenAfterProductDeletion() {
        service.unfollow(2L, "deleted");
        verify(follows).deleteById("2:deleted");
        verifyNoInteractions(products);
    }
}
