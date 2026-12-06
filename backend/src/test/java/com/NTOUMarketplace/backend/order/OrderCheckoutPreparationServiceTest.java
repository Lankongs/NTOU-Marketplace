
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class OrderCheckoutPreparationServiceTest {

    private ProductRepository productRepository;
    private SellerShippingSettingsService shippingService;
    private OrderCheckoutPreparationService preparationService;

    // 每次測試前建立假 Repository 與 Service
    // 不連接真正的 MongoDB
    @BeforeEach
    void setUp() {

        productRepository = mock(ProductRepository.class);
        shippingService = mock(SellerShippingSettingsService.class);

        OrderCheckoutValidator validator =
                new OrderCheckoutValidator(productRepository);

        preparationService = new OrderCheckoutPreparationService(
                validator,
                productRepository,
                shippingService
        );
    }

    // 建立模擬商品
    private Product createProduct(
            Long sellerId, String name, int price) {

        return Product.createDirect(
                sellerId,
                name,
                "測試商品",
                List.of("meet", "seven"),
                "",
                List.of("二手"),
                price,
                10
        );
    }

    // 建立一個賣家群組
    private CreateOrderRequest.Group group(
            String productId, int quantity) {

        return new CreateOrderRequest.Group(
                List.of(new CreateOrderRequest.Item(
                        productId, quantity)),
                "seven",
                Map.of()
        );
    }

    // 測試 1：金額應由後端商品價格和運費計算
    @Test
    void shouldCalculateCorrectTotal() {

        Product book = createProduct(20L, "二手課本", 300);
        Product mouse = createProduct(20L, "滑鼠", 200);

        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(book));

        when(productRepository.findById("mouse001"))
                .thenReturn(Optional.of(mouse));

        when(shippingService.getShippingFee(20L, "seven"))
                .thenReturn(60);

        CreateOrderRequest.Group orderGroup =
                new CreateOrderRequest.Group(
                        List.of(
                                new CreateOrderRequest.Item("book001", 2),
                                new CreateOrderRequest.Item("mouse001", 1)
                        ),
                        "seven",
                        Map.of()
                );

        CreateOrderRequest request =
                new CreateOrderRequest(List.of(orderGroup));

        var result = preparationService.prepare(request, 10L);

        assertEquals(1, result.size());
        assertEquals(20L, result.get(0).sellerId());
        assertEquals(2, result.get(0).items().size());

        // 300 × 2 + 200 = 800
        assertEquals(800, result.get(0).subtotal());

        // 運費 = 60
        assertEquals(60, result.get(0).shippingFee());

        // 總金額 = 860
        assertEquals(860, result.get(0).totalAmount());
    }

    // 測試 2：同一位賣家不能重複出現在不同群組
    @Test
    void duplicateSellerGroupsShouldFail() {

        Product book = createProduct(20L, "課本", 300);
        Product mouse = createProduct(20L, "滑鼠", 200);

        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(book));

        when(productRepository.findById("mouse001"))
                .thenReturn(Optional.of(mouse));

        when(shippingService.getShippingFee(20L, "seven"))
                .thenReturn(60);

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(
                        group("book001", 1),
                        group("mouse001", 1)
                )
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> preparationService.prepare(request, 10L)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    // 測試 3：賣家沒有設定運費時不能結帳
    @Test
    void missingShippingFeeShouldFail() {

        Product book = createProduct(20L, "課本", 300);

        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(book));

        when(shippingService.getShippingFee(20L, "seven"))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "賣家尚未設定此配送方式的運費"
                ));

        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(group("book001", 1))
                );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> preparationService.prepare(request, 10L)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }
}
