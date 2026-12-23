
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class OrderCheckoutValidatorTest {

    private ProductRepository productRepository;
    private OrderCheckoutValidator validator;

    // 每次測試前建立假的 Repository，不連接 MongoDB
    @BeforeEach
    void setUp() {

        productRepository = mock(ProductRepository.class);

        validator =
                new OrderCheckoutValidator(productRepository);
    }

    // 建立測試用的直購商品
    // 商品預設支援 meet（校內面交）
    private Product createProduct(Long sellerId, int stock) {

        return Product.createDirect(
                sellerId,
                "測試課本",
                "測試商品",
                List.of("meet"),
                "",
                List.of("課本"),
                300,
                stock
        );
    }

    // 建立單一商品的結帳請求
    private CreateOrderRequest createRequest(int quantity) {

        CreateOrderRequest.Item item =
                new CreateOrderRequest.Item(
                        "product001",
                        quantity
                );

        CreateOrderRequest.Group group =
                new CreateOrderRequest.Group(
                        List.of(item),
                        "meet",
                        Map.of("meetingPlace", "海大圖書館")
                );

        return new CreateOrderRequest(List.of(group));
    }

    // 測試 1：正常商品應該通過驗證
    @Test
    void validProductShouldPass() {

        Product product = createProduct(20L, 5);

        when(productRepository.findById("product001"))
                .thenReturn(Optional.of(product));

        assertDoesNotThrow(() ->
                validator.validateProducts(
                        createRequest(2),
                        10L
                )
        );
    }

    // 測試 2：庫存不足應該拒絕下單
    @Test
    void insufficientStockShouldFail() {

        Product product = createProduct(20L, 1);

        when(productRepository.findById("product001"))
                .thenReturn(Optional.of(product));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> validator.validateProducts(
                        createRequest(3),
                        10L
                )
        );

        assertEquals(
                409,
                exception.getStatusCode().value()
        );
    }

    // 測試 3：不能購買自己的商品
    @Test
    void buyingOwnProductShouldFail() {

        Product product = createProduct(10L, 5);

        when(productRepository.findById("product001"))
                .thenReturn(Optional.of(product));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> validator.validateProducts(
                        createRequest(1),
                        10L
                )
        );

        assertEquals(
                400,
                exception.getStatusCode().value()
        );
    }

    // 測試 4：同一商品不能重複提交
    @Test
    void duplicateProductShouldFail() {

        Product product = createProduct(20L, 5);

        when(productRepository.findById("product001"))
                .thenReturn(Optional.of(product));

        CreateOrderRequest.Item item =
                new CreateOrderRequest.Item("product001", 1);

        CreateOrderRequest.Group group =
                new CreateOrderRequest.Group(
                        List.of(item, item),
                        "meet",
                        Map.of()
                );

        CreateOrderRequest request =
                new CreateOrderRequest(List.of(group));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> validator.validateProducts(
                        request,
                        10L
                )
        );

        assertEquals(
                400,
                exception.getStatusCode().value()
        );
    }

    // 測試 5：商品不支援所選配送方式時，應拒絕下單
    @Test
    void unsupportedShippingMethodShouldFail() {

        // 測試商品只支援 meet，卻選擇 seven
        Product product = createProduct(20L, 5);

        when(productRepository.findById("product001"))
                .thenReturn(Optional.of(product));

        CreateOrderRequest.Group group =
                new CreateOrderRequest.Group(
                        List.of(
                                new CreateOrderRequest.Item(
                                        "product001",
                                        1
                                )
                        ),
                        "seven",
                        Map.of()
                );

        CreateOrderRequest request =
                new CreateOrderRequest(List.of(group));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> validator.validateProducts(
                        request,
                        10L
                )
        );

        assertEquals(
                409,
                exception.getStatusCode().value()
        );
    }

    // 測試 6：不合法的配送代碼應被拒絕
    @Test
    void invalidShippingCodeShouldFail() {

        CreateOrderRequest.Group group =
                new CreateOrderRequest.Group(
                        List.of(
                                new CreateOrderRequest.Item(
                                        "product001",
                                        1
                                )
                        ),
                        "drone",
                        Map.of()
                );

        CreateOrderRequest request =
                new CreateOrderRequest(List.of(group));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> validator.validateProducts(
                        request,
                        10L
                )
        );

        assertEquals(
                400,
                exception.getStatusCode().value()
        );

        // 不合法的配送方式不應查詢商品資料庫
        verifyNoInteractions(productRepository);
    }

    // 測試 7：商品已被刪除，不能下單
    @Test
    void deletedProductShouldFail() {

        when(productRepository.findById("product001"))
                .thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> validator.validateProducts(
                        createRequest(1),
                        10L
                )
        );

        assertEquals(
                404,
                exception.getStatusCode().value()
        );
    }

    // 測試 8：商品已下架，不能下單
    @Test
    void delistedProductShouldFail() {

        Product product = mock(Product.class);

        when(product.getShipping())
                .thenReturn(List.of("meet"));

        when(product.getType())
                .thenReturn("direct");

        when(product.getStatus())
                .thenReturn("delisted");

        when(productRepository.findById("product001"))
                .thenReturn(Optional.of(product));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> validator.validateProducts(
                        createRequest(1),
                        10L
                )
        );

        assertEquals(
                409,
                exception.getStatusCode().value()
        );
    }

    // 測試 9：商品庫存為 0，不能下單
    @Test
    void soldOutProductShouldFail() {

        Product product = createProduct(20L, 0);

        when(productRepository.findById("product001"))
                .thenReturn(Optional.of(product));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> validator.validateProducts(
                        createRequest(1),
                        10L
                )
        );

        assertEquals(
                409,
                exception.getStatusCode().value()
        );
    }

}
