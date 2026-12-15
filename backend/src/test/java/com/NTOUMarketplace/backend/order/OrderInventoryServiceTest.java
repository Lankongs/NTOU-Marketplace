
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.product.Product;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class OrderInventoryServiceTest {

    private MongoTemplate mongoTemplate;
    private OrderInventoryService inventoryService;

    // 每次測試前建立假的 MongoTemplate
    // 不連接真正的 MongoDB
    @BeforeEach
    void setUp() {

        mongoTemplate = mock(MongoTemplate.class);

        inventoryService =
                new OrderInventoryService(mongoTemplate);
    }

    // 建立測試用商品
    private Product createProduct(int stock) {

        return Product.createDirect(
                20L,
                "二手課本",
                "測試商品",
                List.of("meet"),
                "",
                List.of("二手"),
                300,
                stock
        );
    }

    // 測試 1：庫存足夠時可以成功扣除
    @Test
    void shouldDecreaseStockSuccessfully() {

        // 模擬 MongoDB 更新完成後，庫存剩 3 件
        Product updatedProduct = createProduct(3);

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Product.class)
        )).thenReturn(updatedProduct);

        Product result = inventoryService.decreaseStock(
                "product001",
                2
        );

        assertNotNull(result);
        assertEquals(3, result.getQuantity());

        // 確認呼叫了一次 MongoDB 原子更新
        verify(mongoTemplate, times(1)).findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Product.class)
        );
    }

    // 測試 2：沒有符合條件的商品時應拒絕
    @Test
    void insufficientStockShouldFail() {

        // 模擬庫存不足，MongoDB 沒有更新任何商品
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Product.class)
        )).thenReturn(null);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> inventoryService.decreaseStock(
                        "product001",
                        5
                )
        );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode()
        );
    }

    // 測試 3：數量為 0 時應拒絕
    @Test
    void zeroQuantityShouldFail() {

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> inventoryService.decreaseStock(
                        "product001",
                        0
                )
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        // 不合法的請求不應操作資料庫
        verifyNoInteractions(mongoTemplate);
    }

    // 測試 4：負數數量應拒絕
    @Test
    void negativeQuantityShouldFail() {

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> inventoryService.decreaseStock(
                        "product001",
                        -3
                )
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        verifyNoInteractions(mongoTemplate);
    }

    // 測試 5：空商品 ID 應拒絕
    @Test
    void blankProductIdShouldFail() {

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> inventoryService.decreaseStock(
                        " ",
                        1
                )
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        verifyNoInteractions(mongoTemplate);
    }

    // 測試 6：扣減後庫存歸零時，應同步將商品狀態轉為 sold
    @Test
    void shouldMarkProductSoldWhenStockReachesZero() {

        Product zeroStockProduct = createProduct(0);
        Product soldProduct = mock(Product.class);
        when(soldProduct.getQuantity()).thenReturn(0);
        when(soldProduct.getStatus()).thenReturn("sold");

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(Product.class)
        )).thenReturn(zeroStockProduct, soldProduct);

        Product result = inventoryService.decreaseStock(
                "product001",
                2
        );

        assertNotNull(result);
        assertEquals(0, result.getQuantity());
        assertEquals("sold", result.getStatus());

        var updateCaptor =
                org.mockito.ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate, times(2)).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(Product.class)
        );

        var secondSet = (org.bson.Document)
                updateCaptor.getAllValues()
                        .get(1)
                        .getUpdateObject()
                        .get("$set");
        assertNotNull(secondSet);
        assertEquals("sold", secondSet.getString("status"));
    }
}
