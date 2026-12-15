
package com.NTOUMarketplace.backend.order;

import java.util.List;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/orders/submissions")
public class OrderSubmissionQueryController {

    private final OrderSubmissionService submissionService;
    private final MemberRepository memberRepository;

    // 安全取消需先通過真實 MongoDB 競態測試，預設不開放。
    @Value("${checkout.abandonment.enabled:false}")
    private boolean abandonmentEnabled;

    public OrderSubmissionQueryController(
            OrderSubmissionService submissionService,
            MemberRepository memberRepository) {

        this.submissionService = submissionService;
        this.memberRepository = memberRepository;
    }

    // 只回傳結帳狀態和訂單 ID
    public record SubmissionStatusResponse(
            String status,
            List<String> orderIds
    ) {
    }

    @PostMapping("/{requestKey}/cancel")
    public SubmissionStatusResponse cancelSubmission(
            Authentication auth,
            @PathVariable String requestKey) {

        if (!abandonmentEnabled) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "結帳安全註銷尚未開放，請先查詢原訂單狀態");
        }

        Long buyerId = resolveBuyerId(auth);
        OrderSubmission result = submissionService.cancelSubmission(
                buyerId, requestKey);

        if (!"cancelled".equals(result.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "尚未確認 UUID 已註銷");
        }

        return new SubmissionStatusResponse("cancelled", List.of());
    }

    private Long resolveBuyerId(Authentication auth) {

        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入");
        }

        Long buyerId = memberRepository.find(auth.getName())
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED,
                                "找不到登入會員"))
                .id();

        return buyerId;
    }

    @GetMapping("/{requestKey}")
    public SubmissionStatusResponse getSubmissionStatus(
            Authentication auth,
            @PathVariable String requestKey) {

        Long buyerId = resolveBuyerId(auth);

        OrderSubmission submission = submissionService
                .findByBuyerAndRequestKey(buyerId, requestKey)
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "尚未找到這筆結帳紀錄"));

        return new SubmissionStatusResponse(
                submission.getStatus(),
                submission.getOrderIds() == null
                        ? List.of()
                        : List.copyOf(submission.getOrderIds())
        );
    }
}
