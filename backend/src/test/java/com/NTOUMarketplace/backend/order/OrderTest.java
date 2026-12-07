
package com.NTOUMarketplace.backend.order;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class OrderTest {

    // 建立測試用商品
    private List<OrderItem> createItems() {

        OrderItem book = new OrderItem(
                "book001",
                null,
                "二手課本",
                null,
                300,
                2
        );

        return List.of(book);
    }

    // 測試 1：正常建立訂單
    @Test
    void shouldCreateProcessingOrder() {

        Order order = Order.createProcessing(
                10L,
                20L,
                "買家",
                "賣家",
                createItems(),
                "seven",
                Map.of("storeName", "海大附近門市"),
                60,
                600,
                660
        );

        assertEquals(10L, order.getBuyerId());
        assertEquals(20L, order.getSellerId());
        assertEquals("processing", order.getStatus());

        assertEquals(600, order.getSubtotal());
        assertEquals(60, order.getShippingFee());
        assertEquals(660, order.getTotalAmount());

        assertEquals("pending", order.getPaymentStatus());
        assertEquals("pending", order.getShipmentStatus());

        assertNotNull(order.getCreatedAt());
        assertFalse(order.isInventoryAdjusted());
    }

    // 測試 2：買家不能是賣家本人
    @Test
    void buyingOwnProductShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> Order.createProcessing(
                        10L,
                        10L,
                        "買家",
                        "賣家",
                        createItems(),
                        "seven",
                        Map.of(),
                        60,
                        600,
                        660
                )
        );
    }

    // 測試 3：錯誤的總金額必須被拒絕
    @Test
    void incorrectTotalShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> Order.createProcessing(
                        10L,
                        20L,
                        "買家",
                        "賣家",
                        createItems(),
                        "seven",
                        Map.of(),
                        60,
                        600,
                        100
                )
        );
    }

    // 測試 4：不能建立沒有商品的訂單
    @Test
    void emptyItemsShouldFail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> Order.createProcessing(
                        10L,
                        20L,
                        "買家",
                        "賣家",
                        List.of(),
                        "meet",
                        Map.of(),
                        0,
                        0,
                        0
                )
        );
    }
}
