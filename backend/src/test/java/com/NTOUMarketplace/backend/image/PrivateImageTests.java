package com.NTOUMarketplace.backend.image;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PrivateImageTests {
    @Test void checksParentAndUploaderBeforeReturningAnyBytes() {
        var db = mock(MongoTemplate.class);
        var file = new PrivateImage("img", "REPORT", "r", 9, "image/png", new byte[]{5});
        when(db.findById("img", PrivateImage.class)).thenReturn(file);
        assertThrows(ResponseStatusException.class, () -> PrivateImage.read(db, "MESSAGE", "r", 9, "img"));
        assertThrows(ResponseStatusException.class, () -> PrivateImage.read(db, "REPORT", "other", 9, "img"));
        assertThrows(ResponseStatusException.class, () -> PrivateImage.read(db, "REPORT", "r", 3, "img"));
        assertThrows(ResponseStatusException.class, () -> PrivateImage.read(db, "REPORT", "r", 9, "missing"));
        var response = PrivateImage.read(db, "REPORT", "r", 9, "img");
        assertArrayEquals(file.data(), response.getBody());
        assertTrue(response.getHeaders().getCacheControl().contains("no-store"));
    }
}
