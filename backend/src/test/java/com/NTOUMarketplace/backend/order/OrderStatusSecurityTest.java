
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

@WebMvcTest(OrderStatusController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
public class OrderStatusSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    // 使用 Mock 取代資料庫相關元件
    // 不會連接 MongoDB
    @MockitoBean
    private MemberRepository memberRepository;

    @MockitoBean
    private OrderStatusService statusService;

    private static final String ORDER_ID = "order123";

    private static final Long BUYER_ID = 100L;
    private static final Long SELLER_ID = 200L;

    // ==========================================
    // 建立測試會員資料
    // ==========================================

    private void mockMember(
            String account,
            Long memberId) {

        var member = new MemberRepository.Member(
                memberId,
                account,
                "測試會員",
                "test-hash",
                null,
                null
        );

        when(memberRepository.find(account))
                .thenReturn(Optional.of(member));
    }

    // ==========================================
    // 測試 1：未登入不能確認收款
    // ==========================================

    @Test
    void shouldRejectUnauthenticatedPayment()
            throws Exception {

        mockMvc.perform(
                post(
                        "/api/orders/{orderId}/confirm-payment",
                        ORDER_ID
                )
                        .with(csrf())
        )
                .andExpect(status().isUnauthorized());

        // 不可以進入訂單狀態更新流程
        verifyNoInteractions(statusService);
        verifyNoInteractions(memberRepository);
    }

    // ==========================================
    // 測試 2：已登入但沒有 CSRF，不能確認收款
    // ==========================================

    @Test
    void shouldRejectPaymentWithoutCsrf()
            throws Exception {

        mockMvc.perform(
                post(
                        "/api/orders/{orderId}/confirm-payment",
                        ORDER_ID
                )
                        .with(user("seller01").roles("MEMBER"))
        )
                .andExpect(status().isForbidden());

        verifyNoInteractions(statusService);
        verifyNoInteractions(memberRepository);
    }

    // ==========================================
    // 測試 3：合法賣家可以確認收款
    // ==========================================

    @Test
    void shouldAllowPaymentWithValidCsrf()
            throws Exception {

        mockMember("seller01", SELLER_ID);

        when(statusService.confirmPayment(
                ORDER_ID,
                SELLER_ID
        )).thenReturn(new Order());

        mockMvc.perform(
                post(
                        "/api/orders/{orderId}/confirm-payment",
                        ORDER_ID
                )
                        .with(user("seller01").roles("MEMBER"))
                        .with(csrf())
        )
                .andExpect(status().isOk());

        // 確認使用真正登入會員的 ID
        verify(statusService).confirmPayment(
                ORDER_ID,
                SELLER_ID
        );
    }

    // ==========================================
    // 測試 4：合法賣家可以確認出貨
    // ==========================================

    @Test
    void shouldAllowShipmentWithValidCsrf()
            throws Exception {

        mockMember("seller01", SELLER_ID);

        when(statusService.shipOrder(
                ORDER_ID,
                SELLER_ID,
                "TRACK123456"
        )).thenReturn(new Order());

        mockMvc.perform(
                post(
                        "/api/orders/{orderId}/ship",
                        ORDER_ID
                )
                        .with(user("seller01").roles("MEMBER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "trackingNumber": "TRACK123456"
                                }
                                """)
        )
                .andExpect(status().isOk());

        verify(statusService).shipOrder(
                ORDER_ID,
                SELLER_ID,
                "TRACK123456"
        );
    }

    // ==========================================
    // 測試 5：合法買家可以完成交易
    // ==========================================

    @Test
    void shouldAllowCompletionWithValidCsrf()
            throws Exception {

        mockMember("buyer01", BUYER_ID);

        when(statusService.completeOrder(
                ORDER_ID,
                BUYER_ID
        )).thenReturn(new Order());

        mockMvc.perform(
                post(
                        "/api/orders/{orderId}/complete",
                        ORDER_ID
                )
                        .with(user("buyer01").roles("MEMBER"))
                        .with(csrf())
        )
                .andExpect(status().isOk());

        verify(statusService).completeOrder(
                ORDER_ID,
                BUYER_ID
        );
    }

    // ==========================================
    // 測試 6：CSRF 無效時不能完成交易
    // ==========================================

    @Test
    void shouldRejectCompletionWithInvalidCsrf()
            throws Exception {

        mockMvc.perform(
                post(
                        "/api/orders/{orderId}/complete",
                        ORDER_ID
                )
                        .with(user("buyer01").roles("MEMBER"))
                        .with(csrf().useInvalidToken())
        )
                .andExpect(status().isForbidden());

        verifyNoInteractions(statusService);
        verifyNoInteractions(memberRepository);
    }
}
