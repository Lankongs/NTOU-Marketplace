
package com.NTOUMarketplace.backend.order;

import java.util.List;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/orders/submissions")
public class OrderSubmissionQueryController {

    private final OrderSubmissionService submissionService;
    private final MemberRepository memberRepository;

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

    @GetMapping("/{requestKey}")
    public SubmissionStatusResponse getSubmissionStatus(
            Authentication auth,
            @PathVariable String requestKey) {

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
