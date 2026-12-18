package com.NTOUMarketplace.backend.history;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.product.ProductSummaryView;
import java.security.Principal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/me/history")
public class BrowsingHistoryController {
    private final BrowsingHistoryService history;
    private final MemberRepository members;

    public BrowsingHistoryController(BrowsingHistoryService history, MemberRepository members) {
        this.history = history;
        this.members = members;
    }

    private long memberId(Principal principal) {
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return members.find(principal.getName()).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)).id();
    }

    @GetMapping
    public List<ProductSummaryView> list(Principal principal) {
        return history.list(memberId(principal));
    }

    @PostMapping("/products/{productId}")
    public boolean recordView(Principal principal, @PathVariable String productId) {
        history.recordView(memberId(principal), productId);
        return true;
    }

    @PostMapping("/clear")
    public boolean clear(Principal principal) {
        history.clear(memberId(principal));
        return true;
    }
}
