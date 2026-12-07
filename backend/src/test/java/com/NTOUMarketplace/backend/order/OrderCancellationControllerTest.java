
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Optional;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

public class OrderCancellationControllerTest {

    private MockMvc mockMvc;

    private MemberRepository memberRepository;
    private OrderCancellationService cancellationService;

    private ValidatorFactory validatorFactory;

    private static final String ORDER_ID = "order123";
    private static final Long BUYER_ID = 100L;

    @BeforeEach
    void setUp() {

        memberRepository = mock(MemberRepository.class);

        cancellationService =
                mock(OrderCancellationService.class);

        OrderCancellationController controller =
                new OrderCancellationController(
                        memberRepository,
                        cancellationService
                );

        validatorFactory =
                Validation.buildDefaultValidatorFactory();

        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setValidator(
                        new SpringValidatorAdapter(
                                validatorFactory.getValidator()
                        )
                )
                .build();
    }

    @AfterEach
    void tearDown() {

        if (validatorFactory != null) {
            validatorFactory.close();
        }
    }

    // 模擬已登入的會員
    private UsernamePasswordAuthenticationToken buyerAuth() {

        return new UsernamePasswordAuthenticationToken(
                "buyer01",
                "N/A",
                List.of(
                        new SimpleGrantedAuthority(
                                "ROLE_MEMBER"
                        )
                )
        );
    }

    // 建立一位測試會員
    private MemberRepository.Member buyer() {

        return new MemberRepository.Member(
                BUYER_ID,
                "buyer01",
                "測試買家",
                "test-hash",
                null,
                null
        );
    }

    // ==========================================
    // 測試 1：登入買家可以取消訂單
    // ==========================================

    @Test
    void shouldCancelOrderForAuthenticatedBuyer()
            throws Exception {

        when(memberRepository.find("buyer01"))
                .thenReturn(Optional.of(buyer()));

        // Mock Service，不會真的寫入資料庫
        when(cancellationService.cancelOrder(
                ORDER_ID,
                BUYER_ID,
                "不需要了"
        )).thenReturn(new Order());

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .principal(buyerAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "不需要了"
                                }
                                """)
        )
                .andExpect(status().isOk());

        // 確認使用登入會員的 ID
        verify(cancellationService).cancelOrder(
                ORDER_ID,
                BUYER_ID,
                "不需要了"
        );
    }

    // ==========================================
    // 測試 2：未登入不能取消訂單
    // ==========================================

    @Test
    void shouldRejectUnauthenticatedRequest()
            throws Exception {

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "不需要了"
                                }
                                """)
        )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(cancellationService);
        verifyNoInteractions(memberRepository);
    }

    // ==========================================
    // 測試 3：不存在的會員不能取消訂單
    // ==========================================

    @Test
    void shouldRejectUnknownMember()
            throws Exception {

        when(memberRepository.find("buyer01"))
                .thenReturn(Optional.empty());

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .principal(buyerAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "不需要了"
                                }
                                """)
        )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(cancellationService);
    }

    // ==========================================
    // 測試 4：取消原因不能為空
    // ==========================================

    @Test
    void shouldRejectBlankReason()
            throws Exception {

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .principal(buyerAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "   "
                                }
                                """)
        )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(cancellationService);
    }

    // ==========================================
    // 測試 5：取消原因不能超過 200 字元
    // ==========================================

    @Test
    void shouldRejectReasonTooLong()
            throws Exception {

        String longReason = "a".repeat(201);

        String json = """
                {
                  "reason": "%s"
                }
                """.formatted(longReason);

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .principal(buyerAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
        )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(cancellationService);
    }
}
