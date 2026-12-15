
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


    // 測試 5：即時試算不需要完整配送資料，
    // 但正式結帳預覽仍然需要驗證配送資料。
    @Test
    void estimateShouldWorkWithoutShippingInfo() {

        // 1. 建立測試商品：一件 300 元，庫存 10 件
        Product book = createProduct(
                20L, "測試課本", 300
        );

        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(book));

        // 2. 模擬賣家設定的超商運費：35 元
        when(shippingService.getShippingFee(20L, "seven"))
                .thenReturn(35);

        // 3. 購買兩件，但不填寫配送資訊
        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(
                                new CreateOrderRequest.Group(
                                        List.of(
                                                new CreateOrderRequest.Item(
                                                        "book001", 2
                                                )
                                        ),
                                        "seven",
                                        Map.of()
                                )
                        )
                );

        // 4. 即時金額試算應該成功
        var results = preparationService.estimate(
                request, 10L
        );

        assertEquals(1, results.size());

        var result = results.get(0);

        assertEquals(20L, result.sellerId());
        assertEquals("seven", result.shippingCode());

        // 300 × 2 = 600
        assertEquals(600, result.subtotal());

        // 運費 35 元
        assertEquals(35, result.shippingFee());

        // 600 + 35 = 635
        assertEquals(635, result.totalAmount());

        assertEquals(1, result.items().size());
        assertEquals(2, result.items().get(0).quantity());

        // 確認有向賣家運費服務查詢運費
        verify(shippingService).getShippingFee(
                20L, "seven"
        );

        // 5. 同一筆資料如果用正式預覽，必須被拒絕
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> preparationService.prepare(
                        request, 10L
                )
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }


    // 測試 6：商品價格變動後，必須取得最新價格
    @Test
    void priceChangedShouldUseLatestPrice() {

        // 原本商品價格 300 元
        Product oldProduct = createProduct(
                20L, "二手課本", 300
        );

        // 賣家修改後價格為 400 元
        Product newProduct = createProduct(
                20L, "二手課本", 400
        );

        // 模擬第一次查詢舊價格，
        // 第二次查詢新價格
        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(oldProduct))
                .thenReturn(Optional.of(oldProduct))
                .thenReturn(Optional.of(newProduct))
                .thenReturn(Optional.of(newProduct));

        when(shippingService.getShippingFee(20L, "seven"))
                .thenReturn(60);

        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(group("book001", 1))
                );

        // 第一次預覽
        var first = preparationService.prepare(
                request, 10L
        );

        assertEquals(300, first.get(0).subtotal());
        assertEquals(360, first.get(0).totalAmount());

        // 第二次預覽：取得最新價格
        var second = preparationService.prepare(
                request, 10L
        );

        assertEquals(400, second.get(0).subtotal());
        assertEquals(460, second.get(0).totalAmount());

        assertEquals(
                400,
                second.get(0).items().get(0).unitPrice()
        );

        // 兩次預覽金額應不同
        assertNotEquals(
                first.get(0).totalAmount(),
                second.get(0).totalAmount()
        );
    }

    // 測試 7：運費變動後，必須重新計算總金額
    @Test
    void shippingFeeChangedShouldUpdateTotal() {

        Product book = createProduct(
                20L, "二手課本", 300
        );

        when(productRepository.findById("book001"))
                .thenReturn(Optional.of(book));

        // 第一次運費 60 元，第二次變成 90 元
        when(shippingService.getShippingFee(20L, "seven"))
                .thenReturn(60, 90);

        CreateOrderRequest request =
                new CreateOrderRequest(
                        List.of(group("book001", 1))
                );

        // 第一次試算
        var first = preparationService.prepare(
                request, 10L
        );

        assertEquals(60, first.get(0).shippingFee());
        assertEquals(360, first.get(0).totalAmount());

        // 第二次試算
        var second = preparationService.prepare(
                request, 10L
        );

        assertEquals(90, second.get(0).shippingFee());
        assertEquals(390, second.get(0).totalAmount());

        // 確認有重新查詢運費
        verify(shippingService, times(2))
                .getShippingFee(20L, "seven");

        assertNotEquals(
                first.get(0).totalAmount(),
                second.get(0).totalAmount()
        );
    }

}
