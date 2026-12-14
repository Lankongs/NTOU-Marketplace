
package com.NTOUMarketplace.backend.cart;

import java.util.List;

public record CartDetailsView(
        String id,
        Long userId,
        List<Item> items
) {

    public record Item(
            String productId,
            String variant,
            Integer quantity,

            String name,
            String image,
            Integer price,
            Integer stock,

            String type,
            String status,

            Long sellerId,
            String sellerName,
            List<String> shipping,

            boolean available,
            String reason
    ) {
    }
}
