package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "product_images")
public class ProductImage {

    @Id
    private String id;
    private String sha256;
    private String contentType;
    private byte[] data;
    private long size;
    private Long uploaderId;
    private Instant createdAt;

    public ProductImage() {
    }

    public ProductImage(
            String sha256,
            String contentType,
            byte[] data,
            long size,
            Long uploaderId) {
        this(sha256, contentType, data, size, uploaderId, Instant.now());
    }

    public ProductImage(
            String sha256,
            String contentType,
            byte[] data,
            long size,
            Long uploaderId,
            Instant createdAt) {
        this.sha256 = sha256;
        this.contentType = contentType;
        this.data = data;
        this.size = size;
        this.uploaderId = uploaderId;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public String getSha256() { return sha256; }
    public String getContentType() { return contentType; }
    public byte[] getData() { return data; }
    public long getSize() { return size; }
    public Long getUploaderId() { return uploaderId; }
    public Instant getCreatedAt() { return createdAt; }
}
