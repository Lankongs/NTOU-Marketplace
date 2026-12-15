
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OrderSubmissionQueryControllerTest {

    private static final String REQUEST_KEY =
            "550e8400-e29b-41d4-a716-446655440000";

    private MockMvc mockMvc;
    private OrderSubmissionService submissionService;
    private MemberRepository memberRepository;

    @BeforeEach
    void setUp() {
        submissionService = mock(OrderSubmissionService.class);
        memberRepository = mock(MemberRepository.class);

        var controller = new OrderSubmissionQueryController(
                submissionService,
                memberRepository
        );

        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .build();
    }

    // 建立模擬登入身分
    private UsernamePasswordAuthenticationToken login() {
        return new UsernamePasswordAuthenticationToken(
                "buyer01",
                "N/A",
                List.of(new SimpleGrantedAuthority("ROLE_MEMBER"))
        );
    }

    // 模擬會員資料
    private void mockBuyer() {
        var member = new MemberRepository.Member(
                100L,
                "buyer01",
                "測試買家",
                "test-hash",
                null,
                null
        );

        when(memberRepository.find("buyer01"))
                .thenReturn(Optional.of(member));
    }

    // 取消 API 預設關閉（即使已登入也不能執行）
    @Test
    void cancellationIsDisabledByDefault() throws Exception {
        mockBuyer();
        mockMvc.perform(
                post("/api/orders/submissions/{requestKey}/cancel", REQUEST_KEY)
                        .principal(login())
        ).andExpect(status().isServiceUnavailable());

        verify(submissionService, never()).cancelSubmission(any(), any());
    }

    @Test
    void cancellationReturnsCancelledOnlyAfterServiceConfirms() throws Exception {
        mockBuyer();
        var controller = new OrderSubmissionQueryController(submissionService, memberRepository);
        ReflectionTestUtils.setField(controller, "abandonmentEnabled", true);
        MockMvc enabledMvc = MockMvcBuilders.standaloneSetup(controller).build();
        var cancelled = OrderSubmission.createCancelled(100L, REQUEST_KEY);
        when(submissionService.cancelSubmission(100L, REQUEST_KEY)).thenReturn(cancelled);

        enabledMvc.perform(
                post("/api/orders/submissions/{requestKey}/cancel", REQUEST_KEY)
                        .principal(login())
        ).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("cancelled"))
                .andExpect(jsonPath("$.orderIds").isEmpty());
    }

    @Test
    void cancellationRejectsUnauthenticatedUserWhenEnabled() throws Exception {
        var controller = new OrderSubmissionQueryController(submissionService, memberRepository);
        ReflectionTestUtils.setField(controller, "abandonmentEnabled", true);
        MockMvc enabledMvc = MockMvcBuilders.standaloneSetup(controller).build();
        enabledMvc.perform(post("/api/orders/submissions/{requestKey}/cancel", REQUEST_KEY))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(submissionService);
    }

    // 測試 1：未登入不能查詢
    @Test
    void shouldRejectUnauthenticatedQuery() throws Exception {
        mockMvc.perform(
                get("/api/orders/submissions/{requestKey}", REQUEST_KEY)
        ).andExpect(status().isUnauthorized());

        verifyNoInteractions(submissionService);
    }

    // 測試 2：成功查詢已完成訂單
    @Test
    void shouldReturnCompletedSubmission() throws Exception {
        mockBuyer();

        var submission = OrderSubmission.create(100L, REQUEST_KEY);
        submission.markCompleted(List.of("order-001", "order-002"));

        when(submissionService.findByBuyerAndRequestKey(
                100L, REQUEST_KEY
        )).thenReturn(Optional.of(submission));

        mockMvc.perform(
                get("/api/orders/submissions/{requestKey}", REQUEST_KEY)
                        .principal(login())
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("completed"))
                .andExpect(jsonPath("$.orderIds[0]").value("order-001"))
                .andExpect(jsonPath("$.orderIds[1]").value("order-002"));
    }

    // 測試 3：UUID 查不到紀錄
    @Test
    void shouldReturn404WhenSubmissionNotFound() throws Exception {
        mockBuyer();

        when(submissionService.findByBuyerAndRequestKey(
                100L, REQUEST_KEY
        )).thenReturn(Optional.empty());

        mockMvc.perform(
                get("/api/orders/submissions/{requestKey}", REQUEST_KEY)
                        .principal(login())
        ).andExpect(status().isNotFound());
    }

    // 測試 4：不能查詢其他買家的訂單
    @Test
    void shouldNotExposeOtherBuyersSubmission() throws Exception {
        mockBuyer();

        // 模擬這筆 UUID 不屬於目前登入的買家
        when(submissionService.findByBuyerAndRequestKey(
                100L, REQUEST_KEY
        )).thenReturn(Optional.empty());

        mockMvc.perform(
                get("/api/orders/submissions/{requestKey}", REQUEST_KEY)
                        .principal(login())
        ).andExpect(status().isNotFound());

        verify(submissionService).findByBuyerAndRequestKey(
                100L, REQUEST_KEY
        );
    }

    // 測試 5：訂單還在處理中
    @Test
    void shouldReturnProcessingStatus() throws Exception {
        mockBuyer();

        var submission = OrderSubmission.create(100L, REQUEST_KEY);

        when(submissionService.findByBuyerAndRequestKey(
                100L, REQUEST_KEY
        )).thenReturn(Optional.of(submission));

        mockMvc.perform(
                get("/api/orders/submissions/{requestKey}", REQUEST_KEY)
                        .principal(login())
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("processing"))
                .andExpect(jsonPath("$.orderIds").isEmpty());
    }
}
