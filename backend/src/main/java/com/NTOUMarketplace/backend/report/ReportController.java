package com.NTOUMarketplace.backend.report;

import java.time.Instant;
import org.springframework.http.ResponseEntity;
import java.util.List;
import com.NTOUMarketplace.backend.image.ImageUpload;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ReportController {
    private final ReportService service;
    public ReportController(ReportService service) { this.service = service; }

    @PostMapping(value = "/reports/attachments", consumes = "multipart/form-data")
    public Report.View submitImages(Authentication auth, @Valid @ModelAttribute ReportService.Submission request,
            MultipartHttpServletRequest files) {
        var images = ImageUpload.files(files, "images", 3, true);
        return service.submit(auth, request, images.stream().map(ImageUpload::read).toList());
    }

    @GetMapping("/reports/{id}/images/{imageId}")
    public ResponseEntity<byte[]> image(Authentication auth, @PathVariable String id,
            @PathVariable String imageId) {
        return service.image(auth, id, imageId, false);
    }

    @PostMapping("/reports")
    public Report.View submit(Authentication auth, @Valid @RequestBody ReportService.Submission request) {
        return service.submit(auth, request);
    }

    @GetMapping("/reports/eligibility")
    public List<Report.Violation> eligible(Authentication auth,
            @RequestParam(required=false) String orderId, @RequestParam(required=false) String productId) {
        return service.eligible(auth, orderId, productId);
    }

    @GetMapping("/reports/mine")
    public List<Report.View> mine(Authentication auth, @RequestParam(defaultValue="0") int page) {
        return service.reports(service.actor(auth, false), null, page).stream().map(Report::view).toList();
    }

    @GetMapping("/reports/{id}")
    public Report.View detail(Authentication auth, @PathVariable String id) {
        return service.detail(id, service.actor(auth, false)).view();
    }

    public record Event(String action, String reason, Instant at) {}
    public record Summary(String status, int warningCount, List<Event> actions) {}

    @GetMapping("/moderation/me")
    public Summary summary(Authentication auth, @RequestParam(defaultValue="0") int page) {
        long member = service.actor(auth, false);
        var state = service.status(member);
        return new Summary(state.status(), state.warningCount(), service.history(member, page).stream()
                .map(a -> new Event(a.actionType(), a.reason(), a.createdAt())).toList());
    }
}
