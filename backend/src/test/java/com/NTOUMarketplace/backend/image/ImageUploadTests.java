package com.NTOUMarketplace.backend.image;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.NTOUMarketplace.backend.product.ProductImageService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

class ImageUploadTests {
    @Test
    void animationControlMustNotBeTreatedAsStaticPng() throws IOException {
        var png = picture("png");
        var modified = java.nio.ByteBuffer.allocate(png.length + 20);
        modified.put(png, 0, 33).putInt(8).put("acTL".getBytes()).putInt(2).putInt(0);
        var crc = new java.util.zip.CRC32();
        crc.update(modified.array(), 37, 12);
        modified.putInt((int) crc.getValue()).put(png, 33, png.length - 33);
        rejected(400, "image/png", modified.array());
    }

    @Test
    void truncatedJpegWithIntactHeaderFailsDecoding() throws IOException {
        byte[] jpeg = picture("jpeg");
        rejected(400, "image/jpeg", Arrays.copyOf(jpeg, jpeg.length - 4));
    }

    @Test
    void transparentStaticWebpRetainsAlpha() throws IOException {
        byte[] bytes = Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");
        var result = ImageUpload.read(file("image/webp", bytes));
        var decoded = ImageIO.read(new java.io.ByteArrayInputStream(result.data()));
        assertEquals(0, decoded.getRGB(0, 0) >>> 24);
    }

    @Test
    void partCountsIncludeUnexpectedFieldNames() throws IOException {
        var request = new org.springframework.mock.web.MockMultipartHttpServletRequest();
        assertThrows(ResponseStatusException.class, () -> ImageUpload.files(request, "images", 3));
        assertTrue(ImageUpload.files(request, "images", 3, true).isEmpty());
        for (int n = 1; n <= 3; n++) {
            request.addFile(new MockMultipartFile("images", "a.png", "image/png", picture("png")));
            assertEquals(n, ImageUpload.files(request, "images", 3).size());
            if (n > 1) assertThrows(ResponseStatusException.class, () -> ImageUpload.files(request, "images", 1));
        }
        request.addFile(new MockMultipartFile("images", "a.png", "image/png", picture("png")));
        assertThrows(ResponseStatusException.class, () -> ImageUpload.files(request, "images", 3));
        request.addFile(file("image/png", picture("png")));
        assertThrows(ResponseStatusException.class, () -> ImageUpload.files(request, "file", 1));
        var optional = new org.springframework.mock.web.MockMultipartHttpServletRequest();
        optional.addFile(new MockMultipartFile("other", "a.png", "image/png", picture("png")));
        assertThrows(ResponseStatusException.class, () -> ImageUpload.files(optional, "images", 3, true));
    }

    private static MockMultipartFile file(String type, byte[] data) {
        return new MockMultipartFile("file", "test.png", type, data);
    }

    private static byte[] picture(String format) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }

    private static void rejected(int status, String type, byte[] data) {
        var error = assertThrows(ResponseStatusException.class, () -> ImageUpload.read(file(type, data)));
        assertEquals(status, error.getStatusCode().value());
    }

    @Test
    void acceptsSupportedContentAndChecksDeclaredType() throws IOException {
        assertEquals("image/png", ImageUpload.read(file("image/png", picture("png"))).contentType());
        assertEquals("image/jpeg", ImageUpload.read(file("image/jpeg", picture("jpeg"))).contentType());
        rejected(400, "image/jpeg", picture("png"));
        rejected(400, "image/png", picture("gif"));
        rejected(400, "image/png", new byte[0]);
        rejected(400, "image/png", Arrays.copyOf(picture("png"), 12));
        rejected(400, "image/jpeg", new byte[] { -1, -40, -1 });
    }

    @Test
    void webpRequiresActualFrameAndConsistentChunkLengths() {
        for (String fixture : new String[] {
                "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA",
                "UklGRh4AAABXRUJQVlA4TBEAAAAvAAAAAAfQ//73v/+BiOh/AAA=" }) {
            byte[] bytes = Base64.getDecoder().decode(fixture);
            assertEquals("image/webp", ImageUpload.read(file("image/webp", bytes)).contentType());
            rejected(400, "image/webp", Arrays.copyOf(bytes, bytes.length - 1));
            bytes[16] = (byte) 0xff;
            rejected(400, "image/webp", bytes);
        }
        rejected(400, "image/webp", new byte[] {'R','I','F','F',4,0,0,0,'W','E','B','P'});
    }

    @Test
    void damagedWebpPayloadAndAnimationAreRejected() {
        // 保留 RIFF 大小、VP8L 簽章與寬高，只破壞壓縮資料。
        byte[] bytes = Base64.getDecoder().decode("UklGRh4AAABXRUJQVlA4TBEAAAAvAAAAAAfQ//73v/+BiOh/AAA=");
        Arrays.fill(bytes, 25, 37, (byte) 0xff);
        rejected(400, "image/webp", bytes);
        var animated = java.nio.ByteBuffer.allocate(56).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        animated.put(bytes, 0, 12).putInt(4, 48).put("VP8X".getBytes()).putInt(10).put((byte) 2);
        animated.position(30);
        animated.put(Base64.getDecoder().decode("UklGRh4AAABXRUJQVlA4TBEAAAAvAAAAAAfQ//73v/+BiOh/AAA="), 12, 26);
        rejected(400, "image/webp", animated.array());
    }

    @Test
    void acceptsFiveMiBAndRejectsOneByteOver() throws IOException {
        int limit = 5 * 1024 * 1024;
        byte[] png = Arrays.copyOf(picture("png"), limit);
        assertEquals(limit, ImageUpload.read(file("image/png", png)).data().length);
        rejected(413, "image/png", Arrays.copyOf(png, limit + 1));
    }

    @Test
    void unauthenticatedUploadIsRejectedBeforeStorage() throws IOException {
        var db = mock(MongoTemplate.class);
        var service = new ProductImageService(db);
        var png = file("image/png", picture("png"));
        var error = assertThrows(ResponseStatusException.class, () -> service.saveImage(png, null));
        assertEquals(401, error.getStatusCode().value());
        verifyNoInteractions(db);
    }
}
