package com.NTOUMarketplace.backend.image;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

// 私人圖片與所屬資料同時寫入，避免產生可單獨讀取的暫存附件。
@Document("private_images")
public record PrivateImage(@Id String id, String ownerType, String ownerId, long uploaderId,
        String contentType, byte[] data) {
    public static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到附件。");
    }

    // 呼叫端先檢查會員權限，再核對附件反向關聯，避免替換網址中的圖片 ID。
    public static ResponseEntity<byte[]> read(MongoTemplate db, String type, String owner, long uploader, String id) {
        var file = db.findById(id, PrivateImage.class);
        if (file == null || !type.equals(file.ownerType()) || !owner.equals(file.ownerId())
                || uploader != file.uploaderId()) throw missing();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(file.contentType())).body(file.data());
    }
}
