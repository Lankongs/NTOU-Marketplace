package com.NTOUMarketplace.backend.product;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.NTOUMarketplace.backend.image.ImageUpload;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/products/images")
public class ProductImageController {

    private final ProductImageService imageService;
    private final MemberRepository members;

    public ProductImageController(ProductImageService imageService, MemberRepository members) {
        this.imageService = imageService;
        this.members = members;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> uploadImage(
            MultipartHttpServletRequest request,
            Authentication auth) {
        long memberId = resolveMemberId(auth);
        ProductImage saved = imageService.saveImage(ImageUpload.files(request, "file", 1).get(0), memberId);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
            "id", saved.getId(),
            "url", "/api/products/images/" + saved.getId()
        ));
    }

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> getImage(@PathVariable String id) {
        ProductImage image = imageService.getImage(id);
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(image.getContentType()))
            .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
            .header("X-Content-Type-Options", "nosniff")
            .body(image.getData());
    }

    private long resolveMemberId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        var member = members.find(auth.getName()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "會員已不存在，請重新登入。"));
        return member.id();
    }
}
