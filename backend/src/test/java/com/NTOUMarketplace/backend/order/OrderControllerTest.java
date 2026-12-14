
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.auth.MemberRepository;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.ArgumentMatchers.*;

public class OrderControllerTest {

    private MockMvc mockMvc;

    private OrderCreationService creationService;
    private OrderDetailService detailService;
    private OrderCheckoutPreparationService preparationService;
    private MemberRepository memberRepository;
    private ValidatorFactory validatorFactory;

    @BeforeEach
    void setUp() {

        // 模擬原本的 Service 與 Repository
        // 不會連線到 MongoDB
        OrderService orderService =
                mock(OrderService.class);

        memberRepository =
                mock(MemberRepository.class);

        creationService =
                mock(OrderCreationService.class);

        detailService = mock(OrderDetailService.class);
        preparationService = mock(OrderCheckoutPreparationService.class);

        // 使用真正的 OrderController
        OrderController controller =
                new OrderController(
                        orderService,
                        memberRepository,
                        creationService,
                        detailService,
                        preparationService
                );

        // 啟用 CreateOrderRequest 的欄位驗證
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

    // 一筆格式正確的結帳請求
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
                        "meetingPlace": "海大校園",
                        "meetingTime": "2026-12-15T15:00"
                      }
                    }
                  ]
                }
                """;
    }

    // 測試 1：未登入不能建立訂單
    @Test
    void shouldRejectUnauthenticatedCheckout()
            throws Exception {

        mockMvc.perform(
                post("/api/orders")
                        .contentType(
                                MediaType.APPLICATION_JSON
                        )
                        .header(
                                "X-Request-Key",
                                "550e8400-e29b-41d4-a716-446655440000"
                        )
                        .content(validRequestJson())
        )
                .andExpect(
                        status().isUnauthorized()
                );

        // 不應進入真正的下單流程
        verifyNoInteractions(creationService);
        verifyNoInteractions(memberRepository);
    }

    // 測試 2：沒有 X-Request-Key 應回傳 400
    @Test
    void shouldRejectMissingRequestKey()
            throws Exception {

        mockMvc.perform(
                post("/api/orders")
                        .contentType(
                                MediaType.APPLICATION_JSON
                        )
                        .content(validRequestJson())
        )
                .andExpect(
                        status().isBadRequest()
                );

        verifyNoInteractions(creationService);
    }

    // 測試 3：商品數量不可為 0
    @Test
    void shouldRejectInvalidQuantity()
            throws Exception {

        String invalidJson = """
                {
                  "groups": [
                    {
                      "items": [
                        {
                          "productId": "test-product-001",
                          "quantity": 0
                        }
                      ],
                      "shippingCode": "meet",
                      "shippingInfo": {
                        "meetingPlace": "海大校園",
                        "meetingTime": "2026-12-15T15:00"
                      }
                    }
                  ]
                }
                """;

        mockMvc.perform(
                post("/api/orders")
                        .contentType(
                                MediaType.APPLICATION_JSON
                        )
                        .header(
                                "X-Request-Key",
                                "550e8400-e29b-41d4-a716-446655440000"
                        )
                        .content(invalidJson)
        )
                .andExpect(
                        status().isBadRequest()
                );

        verifyNoInteractions(creationService);
    }

    // 測試 4：訂單群組不能為空
    @Test
    void shouldRejectEmptyGroups()
            throws Exception {

        String invalidJson = """
                {
                  "groups": []
                }
                """;

        mockMvc.perform(
                post("/api/orders")
                        .contentType(
                                MediaType.APPLICATION_JSON
                        )
                        .header(
                                "X-Request-Key",
                                "550e8400-e29b-41d4-a716-446655440000"
                        )
                        .content(invalidJson)
        )
                .andExpect(
                        status().isBadRequest()
                );

        verifyNoInteractions(creationService);
    }


    // 測試 5：登入會員可以成功建立訂單
    @Test
    void shouldCreateOrdersForAuthenticatedMember()
            throws Exception {

        // 建立一位模擬的登入會員
        var member = new MemberRepository.Member(
                100L,
                "buyer01",
                "測試買家",
                "test-hash",
                null,
                null
        );

        // 模擬會員資料查詢成功
        when(memberRepository.find("buyer01"))
                .thenReturn(Optional.of(member));

        // 模擬訂單建立成功
        // 這裡只測試 Controller，所以不會真的寫入資料庫
        when(creationService.createOrders(
                any(CreateOrderRequest.class),
                eq(100L),
                eq("測試買家"),
                anyString()
        )).thenReturn(List.of());

        // 模擬 Spring Security 的登入身分
        var authentication =
                new UsernamePasswordAuthenticationToken(
                        "buyer01",
                        "N/A",
                        List.of(new SimpleGrantedAuthority(
                                "ROLE_MEMBER"
                        ))
                );

        String requestKey =
                "550e8400-e29b-41d4-a716-446655440000";

        mockMvc.perform(
                post("/api/orders")
                        .principal(authentication)
                        .contentType(
                                MediaType.APPLICATION_JSON
                        )
                        .header("X-Request-Key", requestKey)
                        .content(validRequestJson())
        )
                .andExpect(status().isCreated())
                .andExpect(content().json("[]"));

        // 確認使用正確會員 ID 建立訂單
        verify(creationService).createOrders(
                any(CreateOrderRequest.class),
                eq(100L),
                eq("測試買家"),
                eq(requestKey)
        );
    }

    // 測試 6：登入會員不存在時，不能建立訂單
    @Test
    void shouldRejectUnknownMember()
            throws Exception {

        when(memberRepository.find("unknown"))
                .thenReturn(Optional.empty());

        var authentication =
                new UsernamePasswordAuthenticationToken(
                        "unknown",
                        "N/A",
                        List.of(new SimpleGrantedAuthority(
                                "ROLE_MEMBER"
                        ))
                );

        mockMvc.perform(
                post("/api/orders")
                        .principal(authentication)
                        .contentType(
                                MediaType.APPLICATION_JSON
                        )
                        .header(
                                "X-Request-Key",
                                "550e8400-e29b-41d4-a716-446655440000"
                        )
                        .content(validRequestJson())
        )
                .andExpect(status().isUnauthorized());

        // 會員不存在，不能進入正式下單流程
        verifyNoInteractions(creationService);
    }


    // 測試 7：登入會員可查詢有權查看的訂單
    @Test
    void shouldGetOrderDetailForAuthenticatedMember()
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

        Order order = mock(Order.class);

        when(detailService.getOrderDetail(
                "order123", 100L
        )).thenReturn(order);

        var authentication =
                new UsernamePasswordAuthenticationToken(
                        "buyer01",
                        "N/A",
                        List.of(new SimpleGrantedAuthority(
                                "ROLE_MEMBER"
                        ))
                );

        mockMvc.perform(
                get("/api/orders/order123")
                        .principal(authentication)
        )
                .andExpect(status().isOk());

        verify(detailService).getOrderDetail(
                "order123", 100L
        );
    }

    // 測試 8：未登入不能查看訂單
    @Test
    void shouldRejectUnauthenticatedOrderDetail()
            throws Exception {

        mockMvc.perform(
                get("/api/orders/order123")
        )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(detailService);
    }



    // 測試 9：登入會員可以預覽訂單，不會建立正式訂單
    @Test
    void shouldPreviewOrdersWithoutCreatingOrders()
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

        var preparedOrder =
                new OrderCheckoutPreparationService.PreparedOrder(
                        200L,
                        "meet",
                        0,
                        350,
                        350,
                        List.of()
                );

        when(preparationService.prepare(
                any(CreateOrderRequest.class),
                eq(100L)
        )).thenReturn(List.of(preparedOrder));

        var authentication =
                new UsernamePasswordAuthenticationToken(
                        "buyer01",
                        "N/A",
                        List.of(new SimpleGrantedAuthority(
                                "ROLE_MEMBER"
                        ))
                );

        mockMvc.perform(
                post("/api/orders/preview")
                        .principal(authentication)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson())
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups[0].sellerId").value(200))
                .andExpect(jsonPath("$.groups[0].shippingCode").value("meet"))
                .andExpect(jsonPath("$.groups[0].shippingFee").value(0))
                .andExpect(jsonPath("$.groups[0].subtotal").value(350))
                .andExpect(jsonPath("$.groups[0].totalAmount").value(350))
                .andExpect(jsonPath("$.totalAmount").value(350));

        verify(preparationService).prepare(
                any(CreateOrderRequest.class),
                eq(100L)
        );
        verifyNoInteractions(creationService);
    }

    // 測試 10：未登入不能預覽訂單
    @Test
    void shouldRejectUnauthenticatedPreview()
            throws Exception {

        mockMvc.perform(
                post("/api/orders/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson())
        )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(preparationService);
        verifyNoInteractions(creationService);
    }

    // 測試 11：預覽請求的商品數量不合法，不進入金額試算
    @Test
    void shouldRejectInvalidPreviewQuantity()
            throws Exception {

        String invalidJson = validRequestJson()
                .replace("\"quantity\": 1", "\"quantity\": 0");

        mockMvc.perform(
                post("/api/orders/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson)
        )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(preparationService);
        verifyNoInteractions(creationService);
    }


    // 測試 12：配送資料尚未填寫，也能呼叫即時金額試算
    @Test
    void shouldEstimateWithoutShippingInfoAndWithoutCreatingOrder()
            throws Exception {

        // 1. 模擬已登入的買家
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

        var authentication =
                new UsernamePasswordAuthenticationToken(
                        "buyer01",
                        "N/A",
                        List.of(new SimpleGrantedAuthority(
                                "ROLE_MEMBER"
                        ))
                );

        // 2. 尚未填寫配送資訊
        String requestJson = """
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
                      "shippingInfo": {}
                    }
                  ]
                }
                """;

        // 3. 模擬後端計算結果
        // 商品小計 70、面交運費 0、總額 70
        var preparedOrder =
                new OrderCheckoutPreparationService.PreparedOrder(
                        200L,
                        "meet",
                        0,
                        70,
                        70,
                        List.of()
                );

        when(preparationService.estimate(
                any(CreateOrderRequest.class),
                eq(100L)
        )).thenReturn(List.of(preparedOrder));

        // 4. 呼叫新 API，檢查回傳金額
        mockMvc.perform(
                post("/api/orders/estimate")
                        .principal(authentication)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups[0].sellerId").value(200))
                .andExpect(jsonPath("$.groups[0].shippingCode").value("meet"))
                .andExpect(jsonPath("$.groups[0].shippingFee").value(0))
                .andExpect(jsonPath("$.groups[0].subtotal").value(70))
                .andExpect(jsonPath("$.groups[0].totalAmount").value(70))
                .andExpect(jsonPath("$.totalAmount").value(70));

        // 5. 確認使用 estimate()，而不是正式的 prepare()
        verify(preparationService).estimate(
                argThat(request ->
                        request.groups().get(0).shippingInfo().isEmpty()
                ),
                eq(100L)
        );

        verify(preparationService, never()).prepare(
                any(CreateOrderRequest.class),
                anyLong()
        );

        // 6. 確認沒有真正建立訂單
        verifyNoInteractions(creationService);
    }


}
