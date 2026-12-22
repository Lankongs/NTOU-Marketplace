
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Optional;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.auth.SecurityConfig;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

@WebMvcTest(OrderController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
public class OrderSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    // 使用 Mock 取代資料庫相關的物件
    // 不會連線到 MongoDB
    @MockitoBean
    private MemberRepository memberRepository;

    @MockitoBean
    private OrderService orderService;

    @MockitoBean
    private OrderCreationService creationService;

    @MockitoBean
    private OrderDetailService detailService;

    @MockitoBean
    private OrderCheckoutPreparationService preparationService;

    @Test
    void suspendedSessionCannotCreateOrderEvenWithCsrf() throws Exception {
        when(memberRepository.find("buyer01")).thenReturn(Optional.of(
                new MemberRepository.Member(100L, "buyer01", "買家", "hash", null, null)));
        when(memberRepository.isSuspended(100L)).thenReturn(true);
        mockMvc.perform(post("/api/orders").with(user("buyer01").roles("MEMBER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).header("X-Request-Key", REQUEST_KEY)
                .content(validRequestJson())).andExpect(status().isForbidden());
        verifyNoInteractions(creationService);
    }

    @Test
    void suspendedBuyerCanUsePriorAwardAcrossCheckoutEndpoints() throws Exception {
        when(memberRepository.find("buyer01")).thenReturn(Optional.of(
                new MemberRepository.Member(100L, "buyer01", "買家", "hash", null, null)));
        when(memberRepository.isSuspended(100L)).thenReturn(true);
        when(memberRepository.hasPriorAward(100L, 100L, "test-product-001", false)).thenReturn(true);
        var prepared = List.of(new OrderCheckoutPreparationService.PreparedOrder(
                200L, "meet", 0, 120, 120, List.of(new OrderCheckoutPreparationService.PreparedItem(
                        "test-product-001", "競標", 120, 1, true))));
        when(preparationService.estimate(any(), eq(100L))).thenReturn(prepared);
        when(preparationService.prepare(any(), eq(100L))).thenReturn(prepared);
        for (String path : List.of("/estimate", "/preview", "")) {
            mockMvc.perform(post("/api/orders" + path).with(user("buyer01").roles("MEMBER")).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).header("X-Request-Key", REQUEST_KEY)
                    .content(validRequestJson())).andExpect(status().is(path.isEmpty() ? 201 : 200));
        }
        verify(creationService).createOrders(any(), eq(100L), eq("買家"), eq(REQUEST_KEY));
    }

    private static final String REQUEST_KEY =
            "550e8400-e29b-41d4-a716-446655440000";

    // 一筆合法的結帳 JSON
    private String validRequestJson() {
        return """
                {
                  "groups": [
                    {
                      "items": [
                        {
                          "productId": "test-product-001",
                          "quantity": 1
                        }
                      ],
                      "shippingCode": "meet",
                      "shippingInfo": {
                        "place": "海大校園"
                      }
                    }
                  ]
                }
                """;
    }

    // 測試 1：未登入，即使有 CSRF Token，也不能下單
    @Test
    void shouldRejectUnauthenticatedUser()
            throws Exception {

        mockMvc.perform(
                post("/api/orders")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Request-Key", REQUEST_KEY)
                        .content(validRequestJson())
        )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(creationService);
    }

    // 測試 2：已登入，但沒有 CSRF Token，應被拒絕
    @Test
    void shouldRejectMissingCsrfToken()
            throws Exception {

        mockMvc.perform(
                post("/api/orders")
                        .with(user("buyer01").roles("MEMBER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Request-Key", REQUEST_KEY)
                        .content(validRequestJson())
        )
                .andExpect(status().isForbidden());

        verifyNoInteractions(creationService);
    }

    // 測試 3：登入且提供合法 CSRF Token，可以建立訂單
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

        // 這次只測試 Security + Controller，
        // 下單 Service 暫時用 Mock
        when(creationService.createOrders(
                any(CreateOrderRequest.class),
                eq(100L),
                eq("測試買家"),
                eq(REQUEST_KEY)
        )).thenReturn(List.of());

        mockMvc.perform(
                post("/api/orders")
                        .with(user("buyer01").roles("MEMBER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Request-Key", REQUEST_KEY)
                        .content(validRequestJson())
        )
                .andExpect(status().isCreated())
                .andExpect(content().json("[]"));

        // 確認真正呼叫下單 Service
        verify(creationService).createOrders(
                any(CreateOrderRequest.class),
                eq(100L),
                eq("測試買家"),
                eq(REQUEST_KEY)
        );
    }
}
