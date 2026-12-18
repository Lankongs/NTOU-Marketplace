
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.product.AuctionAward;
import com.NTOUMarketplace.backend.product.Product;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderInventoryService {

    private final MongoTemplate mongoTemplate;

    // 由 Spring Boot 提供 MongoDB 操作工具
    public OrderInventoryService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    // 與建單共用交易，兩筆不同 UUID 也只有一筆能取得得標資格。
    public Product claimAuction(String id, Long buyer, int price) {
        Query query = Query.query(Criteria.where("id").is(id).and("type").is("auction")
                .and("status").is("sold").and("highestBidderId").is(buyer)
                .and("currentPrice").is(price).and("auctionOrdered").ne(true));
        Product p = mongoTemplate.findAndModify(query, new Update().set("auctionOrdered",true),
                FindAndModifyOptions.options().returnNew(true), Product.class);
        if (p == null) throw new ResponseStatusException(HttpStatus.CONFLICT,"得標商品已下單或狀態變更");
        return p;
    }

    public void markAwardOrdered(String productId, Long buyerId, String orderId) {
        if (productId == null || buyerId == null || orderId == null) return;
        mongoTemplate.updateFirst(
            Query.query(Criteria.where("_id").is(productId).and("buyerId").is(buyerId).and("orderId").is(null)),
            new Update().set("orderId", orderId),
            AuctionAward.class
        );
    }

    // 安全扣除指定商品的庫存
    // 檢查庫存和扣除庫存在同一次 MongoDB 更新中完成
    public Product decreaseStock(String productId, int quantity) {

        // 商品 ID 不可為空
        if (productId == null || productId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "商品 ID 不正確");
        }

        // 購買數量必須大於零
        if (quantity <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "購買數量必須大於零");
        }

        // 只允許更新符合下列全部條件的商品：
        // 1. 商品 ID 正確
        // 2. 是直購商品
        // 3. 仍在販售中
        // 4. 剩餘庫存足夠
        Query query = new Query(
                Criteria.where("id").is(productId)
                        .and("type").is("direct")
                        .and("status").is("selling")
                        .and("quantity").gte(quantity)
        );

        // 庫存減少 quantity 件
        Update update = new Update()
                .inc("quantity", -quantity);

        // 回傳更新後的商品資料
        FindAndModifyOptions options =
                FindAndModifyOptions.options()
                        .returnNew(true);

        // MongoDB 在單一商品文件上原子地檢查並扣除庫存
        Product updatedProduct = mongoTemplate.findAndModify(
                query,
                update,
                options,
                Product.class
        );

        // 沒有符合條件的商品，代表商品不可購買或庫存不足
        if (updatedProduct == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "商品已售出、下架或庫存不足，請重新整理");
        }

        // 若扣減後庫存歸零，於同一交易內原子將直購商品狀態轉為 sold
        if (updatedProduct.getQuantity() != null && updatedProduct.getQuantity() <= 0) {
            Query markSoldQuery = new Query(
                    Criteria.where("id").is(productId)
                            .and("type").is("direct")
                            .and("status").is("selling")
                            .and("quantity").lte(0)
            );
            Update markSoldUpdate = new Update().set("status", "sold");
            Product soldProduct = mongoTemplate.findAndModify(
                    markSoldQuery,
                    markSoldUpdate,
                    options,
                    Product.class
            );
            if (soldProduct != null) {
                return soldProduct;
            }
        }

        return updatedProduct;
    }
}
