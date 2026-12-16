
package com.NTOUMarketplace.backend.order;

import java.util.Map;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/shipping-settings")
public class SellerShippingSettingsController {

    private final SellerShippingSettingsService shippingService;
    private final MemberRepository memberRepository;

    // 透過建構子取得運費服務與會員資料庫工具
    public SellerShippingSettingsController(
            SellerShippingSettingsService shippingService,
            MemberRepository memberRepository) {

        this.shippingService = shippingService;
        this.memberRepository = memberRepository;
    }

    // 取得目前登入會員的 ID
    private Long getCurrentMemberId(Authentication auth) {

        // 沒有登入時，拒絕存取
        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "請先登入");
        }

        // 根據登入帳號查詢會員資料
        var member = memberRepository.find(auth.getName())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "找不到登入會員"));

        return member.id();
    }

    // 查詢目前登入賣家的運費設定
    // GET /api/shipping-settings/me
    @GetMapping("/me")
    public Map<String, Integer> getMyShippingSettings(
            Authentication auth) {

        Long sellerId = getCurrentMemberId(auth);

        return shippingService.getFees(sellerId);
    }


    // ==========================================
    // 查詢指定賣家的運費設定
    // GET /api/shipping-settings/sellers/{sellerId}
    // 只回傳運費，不提供會員私人資料
    // ==========================================
    @GetMapping("/sellers/{sellerId}")
    public Map<String, Integer> getSellerShippingSettings(
            @PathVariable Long sellerId) {

        if (sellerId == null || sellerId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "賣家 ID 不正確"
            );
        }

        return shippingService.getFees(sellerId);
    }


    // 新增或更新目前登入賣家的運費設定
    // PUT /api/shipping-settings/me
    @PutMapping("/me")
    public Map<String, Integer> updateMyShippingSettings(
            Authentication auth,
            @RequestBody Map<String, Integer> fees) {

        Long sellerId = getCurrentMemberId(auth);

        SellerShippingSettings saved =
                shippingService.saveFees(sellerId, fees);

        return saved.getFees();
    }
}
