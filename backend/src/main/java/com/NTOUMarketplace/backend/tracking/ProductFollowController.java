package com.NTOUMarketplace.backend.tracking;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/products/{productId}/follow")
public class ProductFollowController {
    private final ProductFollowService follows;
    private final MemberRepository members;

    public ProductFollowController(ProductFollowService follows, MemberRepository members) {
        this.follows = follows;
        this.members = members;
    }

    public record FollowState(boolean following) {}

    @GetMapping
    public FollowState get(@PathVariable String productId, Authentication auth) {
        return new FollowState(follows.isFollowing(memberId(auth), productId));
    }

    @PutMapping
    public FollowState follow(@PathVariable String productId, Authentication auth) {
        follows.follow(memberId(auth), productId);
        return new FollowState(true);
    }

    @DeleteMapping
    public FollowState unfollow(@PathVariable String productId, Authentication auth) {
        follows.unfollow(memberId(auth), productId);
        return new FollowState(false);
    }

    private long memberId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        return members.find(auth.getName()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "會員已不存在，請重新登入。")
        ).id();
    }
}
