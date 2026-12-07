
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

public class OrderStatusControllerTest {

    private static final String ORDER_ID = "order123";

    private static final Long BUYER_ID = 100L;
    private static final Long SELLER_ID = 200L;

    private MockMvc mockMvc;

    private MemberRepository memberRepository;
    private OrderStatusService statusService;

    private ValidatorFactory validatorFactory;

    @BeforeEach
    void setUp() {

        memberRepository =
                mock(MemberRepository.class);

        statusService =
                mock(OrderStatusService.class);

        OrderStatusController controller =
                new OrderStatusController(
                        memberRepository,
                        statusService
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

    // ==========================================
    // 模擬登入身分
    // ==========================================

    private UsernamePasswordAuthenticationToken auth(
            String account) {

        return new UsernamePasswordAuthenticationToken(
                account,
                "N/A",
                List.of(
                        new SimpleGrantedAuthority(
                                "ROLE_MEMBER"
                        )
                )
        );
    }

    // ==========================================
    // 模擬會員資料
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
    // 測試 1：賣家可以呼叫確認收款 API
    // ==========================================

    @Test
    void sellerShouldConfirmPayment()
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
                ).principal(auth("seller01"))
        )
                .andExpect(status().isOk());

        verify(statusService).confirmPayment(
                ORDER_ID,
                SELLER_ID
        );
    }

    // ==========================================
    // 測試 2：賣家可以呼叫出貨 API
    // ==========================================

    @Test
    void sellerShouldShipOrder()
            throws Exception {

        mockMember("seller01", SELLER_ID);

        when(statusService.shipOrder(
                ORDER_ID,
                SELLER_ID,
                "TRACK123456"
        )).thenReturn(new Order());

        mockMvc.perform(
                post("/api/orders/{orderId}/ship", ORDER_ID)
                        .principal(auth("seller01"))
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
    // 測試 3：面交不需要物流追蹤碼
    // ==========================================

    @Test
    void sellerShouldConfirmMeetupDelivery()
            throws Exception {

        mockMember("seller01", SELLER_ID);

        when(statusService.shipOrder(
                ORDER_ID,
                SELLER_ID,
                null
        )).thenReturn(new Order());

        mockMvc.perform(
                post("/api/orders/{orderId}/ship", ORDER_ID)
                        .principal(auth("seller01"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "trackingNumber": null
                                }
                                """)
        )
                .andExpect(status().isOk());

        verify(statusService).shipOrder(
                ORDER_ID,
                SELLER_ID,
                null
        );
    }

    // ==========================================
    // 測試 4：買家可以呼叫完成交易 API
    // ==========================================

    @Test
    void buyerShouldCompleteOrder()
            throws Exception {

        mockMember("buyer01", BUYER_ID);

        when(statusService.completeOrder(
                ORDER_ID,
                BUYER_ID
        )).thenReturn(new Order());

        mockMvc.perform(
                post("/api/orders/{orderId}/complete", ORDER_ID)
                        .principal(auth("buyer01"))
        )
                .andExpect(status().isOk());

        verify(statusService).completeOrder(
                ORDER_ID,
                BUYER_ID
        );
    }

    // ==========================================
    // 測試 5：未登入不能確認收款
    // ==========================================

    @Test
    void unauthenticatedUserCannotConfirmPayment()
            throws Exception {

        mockMvc.perform(
                post(
                        "/api/orders/{orderId}/confirm-payment",
                        ORDER_ID
                )
        )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(statusService);
    }

    // ==========================================
    // 測試 6：會員不存在時不能完成交易
    // ==========================================

    @Test
    void unknownMemberCannotCompleteOrder()
            throws Exception {

        when(memberRepository.find("unknown"))
                .thenReturn(Optional.empty());

        mockMvc.perform(
                post(
                        "/api/orders/{orderId}/complete",
                        ORDER_ID
                ).principal(auth("unknown"))
        )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(statusService);
    }

    // ==========================================
    // 測試 7：物流追蹤碼不能超過 100 字元
    // ==========================================

    @Test
    void shouldRejectTrackingNumberTooLong()
            throws Exception {

        String longTrackingNumber = "A".repeat(101);

        String requestJson = """
                {
                  "trackingNumber": "%s"
                }
                """.formatted(longTrackingNumber);

        mockMvc.perform(
                post("/api/orders/{orderId}/ship", ORDER_ID)
                        .principal(auth("seller01"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson)
        )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(statusService);
    }
}
