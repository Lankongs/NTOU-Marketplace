package com.NTOUMarketplace.backend.admin;

import java.util.List;
import org.springframework.http.ResponseEntity;
import jakarta.validation.Valid;
import com.NTOUMarketplace.backend.moderation.*;
import com.NTOUMarketplace.backend.report.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class AdminReportController {
    private final ReportService service;
    public AdminReportController(ReportService service) { this.service = service; }

    @GetMapping("/reports/{id}/images/{imageId}")
    public ResponseEntity<byte[]> image(Authentication auth, @PathVariable String id,
            @PathVariable String imageId) {
        return service.image(auth, id, imageId, true);
    }

    @GetMapping("/reports")
    public List<Report> list(Authentication auth, @RequestParam(required=false) String status,
            @RequestParam(defaultValue="0") int page) {
        service.actor(auth, true);
        return service.reports(null, status, page);
    }

    @GetMapping("/reports/{id}/fulfilment")
    public java.util.Map<String,String> fulfilment(Authentication auth, @PathVariable String id) {
        service.actor(auth, true);
        return java.util.Map.of("status", service.fulfilment(id));
    }

    @GetMapping("/reports/{id}")
    public Report detail(Authentication auth, @PathVariable String id) {
        service.actor(auth, true);
        return service.detail(id, null);
    }

    @GetMapping("/reports/{id}/products")
    public List<ReportService.RelatedProduct> products(Authentication auth, @PathVariable String id) {
        service.actor(auth, true);
        return service.relatedProducts(id);
    }

    @PostMapping("/reports/{id}/review")
    public Report review(Authentication auth, @PathVariable String id, @Valid @RequestBody ReportService.Review body) {
        return service.review(auth, id, body);
    }

    @GetMapping("/members/{id}/history")
    public List<DisciplinaryAction> history(Authentication auth, @PathVariable long id,
            @RequestParam(defaultValue="0") int page) {
        service.actor(auth, true);
        return service.history(id, page);
    }

    @GetMapping("/suspensions")
    public List<TradingStatus> suspended(Authentication auth, @RequestParam(defaultValue="0") int page) {
        service.actor(auth, true);
        return service.suspensions(page);
    }

    @PostMapping("/members/{id}/restore")
    public TradingStatus restore(Authentication auth, @PathVariable long id, @Valid @RequestBody ReportService.Restore body) {
        return service.restore(auth, id, body);
    }
}
