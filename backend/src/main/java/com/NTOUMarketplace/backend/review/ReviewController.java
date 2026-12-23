package com.NTOUMarketplace.backend.review;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.product.ProductRepository;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/reviews")
public class ReviewController {
    private final ReviewService service;
    private final MemberRepository members;
    private final ProductRepository products;

    public ReviewController(ReviewService service, MemberRepository members, ProductRepository products) {
        this.service = service;
        this.members = members;
        this.products = products;
    }

    private MemberRepository.Member member(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return members.find(auth.getName()).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    @GetMapping("/me")
    public ReviewService.Dashboard mine(Authentication auth) {
        return service.dashboard(member(auth).id());
    }

    @PostMapping("/orders/{id}")
    public Review submit(Authentication auth, @PathVariable String id, @RequestBody Review.Form form) {
        var m = member(auth);
        return service.submit(id,m.id(),m.displayName(),form);
    }

    @GetMapping("/users/{id}")
    public List<ReviewService.Row> user(@PathVariable Long id) {
        return service.user(id);
    }

    @GetMapping("/products/{id}")
    public Map<String, List<ReviewService.Row>> product(@PathVariable String id) {
        var p = products.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if ("delisted".equals(p.getStatus())) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return Map.of("items", service.product(id), "seller",
                p.getSellerId()==null ? List.of() : service.user(p.getSellerId()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> error(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message",
                Objects.toString(ex.getReason(),"無法取得評價")));
    }
}
