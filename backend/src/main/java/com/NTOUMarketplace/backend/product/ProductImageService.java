package com.NTOUMarketplace.backend.product;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProductImageService {

    public static final long MAX_IMAGE_BYTES = 2L * 1024 * 1024;
    private final MongoTemplate mongoTemplate;

    public ProductImageService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @PostConstruct
    void ensureIndexes() {
        mongoTemplate.indexOps(ProductImage.class).createIndex(
            new Index().on("sha256", Sort.Direction.ASC)
                .unique().named("product_images_sha256_unique")
        );
    }

    public ProductImage saveImage(MultipartFile file, Long uploaderId) {
        if (uploaderId == null || uploaderId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請選擇要上傳的圖片檔案。");
        }
        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "圖片大小不可超過 2MB。");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "無法讀取上傳的圖片檔案。");
        }

        if (bytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "圖片檔案不可為空。");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "圖片大小不可超過 2MB。");
        }

        String contentType = detectContentType(bytes);
        if (contentType == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "僅支援 JPEG、PNG 或 WebP 格式的圖片。"
            );
        }

        String sha256 = sha256Hex(bytes);
        ProductImage existing = findBySha256(sha256);
        if (existing != null) {
            return existing;
        }

        try {
            return mongoTemplate.insert(
                new ProductImage(sha256, contentType, bytes, bytes.length, uploaderId)
            );
        } catch (DuplicateKeyException ex) {
            // 併發上傳相同圖片時直接回傳既有圖片
            ProductImage concurrent = findBySha256(sha256);
            if (concurrent != null) {
                return concurrent;
            }
            throw ex;
        }
    }

    public ProductImage getImage(String id) {
        if (id == null || id.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到圖片。");
        }
        ProductImage image = mongoTemplate.findById(id.trim(), ProductImage.class);
        if (image == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到圖片。");
        }
        return image;
    }

    private ProductImage findBySha256(String sha256) {
        return mongoTemplate.findOne(
            Query.query(Criteria.where("sha256").is(sha256)),
            ProductImage.class
        );
    }

    private static String detectContentType(byte[] data) {
        // JPEG: FF D8 FF
        if (data.length >= 3
                && (data[0] & 0xFF) == 0xFF
                && (data[1] & 0xFF) == 0xD8
                && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (data.length >= 8
                && (data[0] & 0xFF) == 0x89
                && data[1] == 0x50
                && data[2] == 0x4E
                && data[3] == 0x47
                && data[4] == 0x0D
                && data[5] == 0x0A
                && data[6] == 0x1A
                && data[7] == 0x0A) {
            return "image/png";
        }
        // WebP: RIFF....WEBP
        if (data.length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
