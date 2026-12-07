
package com.NTOUMarketplace.backend.order;

import java.util.Optional;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.auth.SecurityConfig;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;

import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(OrderCancellationController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
public class OrderCancellationSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    // 使用 Mock 取代資料庫相關元件
    @MockitoBean
    private MemberRepository memberRepository;

    @MockitoBean
    private OrderCancellationService cancellationService;

    private static final String ORDER_ID = "order123";

    private String validRequestJson() {
        return """
                {
                  "reason": "不需要這件商品了"
                }
                """;
    }

    // ==========================================
    // 測試 1：未登入不能取消訂單
    // ==========================================

    @Test
    void shouldRejectUnauthenticatedUser()
            throws Exception {

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson())
        )
                .andExpect(status().isUnauthorized());

        // Security 應該先攔截請求
        verifyNoInteractions(cancellationService);
        verifyNoInteractions(memberRepository);
    }

    // ==========================================
    // 測試 2：登入但缺少 CSRF Token
    // ==========================================

    @Test
    void shouldRejectMissingCsrfToken()
            throws Exception {

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .with(user("buyer01").roles("MEMBER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson())
        )
                .andExpect(status().isForbidden());

        verifyNoInteractions(cancellationService);
        verifyNoInteractions(memberRepository);
    }

    // ==========================================
    // 測試 3：登入並有合法 CSRF Token
    // ==========================================

    @Test
    void shouldAllowAuthenticatedUserWithCsrf()
            throws Exception {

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

        // 模擬取消訂單成功
        when(cancellationService.cancelOrder(
                ORDER_ID,
                100L,
                "不需要這件商品了"
        )).thenReturn(new Order());

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .with(user("buyer01").roles("MEMBER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson())
        )
                .andExpect(status().isOk());

        // 確認 Controller 使用真正登入會員的 ID
        verify(cancellationService).cancelOrder(
                ORDER_ID,
                100L,
                "不需要這件商品了"
        );
    }

    // ==========================================
    // 測試 4：CSRF Token 無效
    // ==========================================

    @Test
    void shouldRejectInvalidCsrfToken()
            throws Exception {

        mockMvc.perform(
                post("/api/orders/{orderId}/cancel", ORDER_ID)
                        .with(user("buyer01").roles("MEMBER"))
                        .with(csrf().useInvalidToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson())
        )
                .andExpect(status().isForbidden());

        verifyNoInteractions(cancellationService);
        verifyNoInteractions(memberRepository);
    }
}
