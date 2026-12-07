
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

    // 每次測試開始前建立假資料庫及服務
    @BeforeEach
    void setUp() {

        productRepository = mock(ProductRepository.class);

        shippingService = mock(
                SellerShippingSettingsService.class
        );

        OrderCheckoutValidator validator =
                new OrderCheckoutValidator(productRepository);

        OrderShippingInfoValidator shippingInfoValidator =
                new OrderShippingInfoValidator();

        preparationService = new OrderCheckoutPreparationService(
                validator,
                shippingInfoValidator,
                productRepository,
                shippingService
        );
    }

    // 建立完整的超商取貨測試資料
    private Map<String, String> validShippingInfo() {

        return Map.of(
                "storeName", "測試門市",
                "storeCode", "123456",
                "storeAddress", "基隆市測試地址",
                "recipientName", "測試買家",
                "phone", "0912345678"
        );
    }

    // 建立測試用的直購商品
    private Product createProduct(
            Long sellerId,
            String name,
            int price) {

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
            String productId,
            int quantity) {

        return new CreateOrderRequest.Group(
                List.of(
                        new CreateOrderRequest.Item(
                                productId,
                                quantity
                        )
                ),
                "seven",
                validShippingInfo()
        );
    }

    // 測試 1：正確計算商品價格及運費
    @Test
    void shouldCalculateCorrectTotal() {

        Product book = createProduct(
                20L, "二手課本", 300);

        Product mouse = createProduct(
                20L, "滑鼠", 200);

        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(book));

        when(productRepository.findById("mouse001"))
                .thenReturn(Optional.of(mouse));

        when(shippingService.getShippingFee(20L, "seven"))
                .thenReturn(60);

        CreateOrderRequest.Group orderGroup =
                new CreateOrderRequest.Group(
                        List.of(
                                new CreateOrderRequest.Item(
                                        "book001", 2),
                                new CreateOrderRequest.Item(
                                        "mouse001", 1)
                        ),
                        "seven",
                        validShippingInfo()
                );

        CreateOrderRequest request =
                new CreateOrderRequest(List.of(orderGroup));

        var result = preparationService.prepare(
                request, 10L);

        assertEquals(1, result.size());

        assertEquals(20L, result.get(0).sellerId());

        assertEquals(2, result.get(0).items().size());

        // 300 × 2 + 200 = 800
        assertEquals(800, result.get(0).subtotal());

        // 運費 60 元
        assertEquals(60, result.get(0).shippingFee());

        // 訂單總金額 860 元
        assertEquals(860, result.get(0).totalAmount());
    }

    // 測試 2：同一賣家不能重複出現在不同群組
    @Test
    void duplicateSellerGroupsShouldFail() {

        Product book = createProduct(
                20L, "課本", 300);

        Product mouse = createProduct(
                20L, "滑鼠", 200);

        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(book));

        when(productRepository.findById("mouse001"))
                .thenReturn(Optional.of(mouse));

        when(shippingService.getShippingFee(20L, "seven"))
                .thenReturn(60);

        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(
                                group("book001", 1),
                                group("mouse001", 1)
                        )
                );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> preparationService.prepare(
                        request, 10L)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }

    // 測試 3：沒有設定運費時，不能結帳
    @Test
    void missingShippingFeeShouldFail() {

        Product book = createProduct(
                20L, "課本", 300);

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
                () -> preparationService.prepare(
                        request, 10L)
        );

        assertEquals(
                HttpStatus.CONFLICT,
                ex.getStatusCode()
        );
    }

    // 測試 4：缺少收件電話時，應拒絕結帳
    @Test
    void missingPhoneShouldFail() {

        Product book = createProduct(
                20L, "課本", 300);

        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(book));

        // 缺少 phone 欄位
        Map<String, String> incompleteInfo = Map.of(
                "storeName", "測試門市",
                "storeCode", "123456",
                "storeAddress", "基隆市測試地址",
                "recipientName", "測試買家"
        );

        CreateOrderRequest.Group orderGroup =
                new CreateOrderRequest.Group(
                        List.of(
                                new CreateOrderRequest.Item(
                                        "book001", 1)
                        ),
                        "seven",
                        incompleteInfo
                );

        CreateOrderRequest request =
                new CreateOrderRequest(List.of(orderGroup));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> preparationService.prepare(
                        request, 10L)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );

        // 收件資訊不完整，不能繼續計算運費
        verifyNoInteractions(shippingService);
    }
}
