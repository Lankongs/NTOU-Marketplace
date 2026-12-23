
package com.NTOUMarketplace.backend.order;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderCheckoutPreparationService {

    private final OrderCheckoutValidator validator;
    private final OrderShippingInfoValidator shippingInfoValidator;
    private final ProductRepository productRepository;
    private final SellerShippingSettingsService shippingService;

    // Spring Boot 自動提供需要的四個元件
    public OrderCheckoutPreparationService(
            OrderCheckoutValidator validator,
            OrderShippingInfoValidator shippingInfoValidator,
            ProductRepository productRepository,
            SellerShippingSettingsService shippingService) {

        this.validator = validator;
        this.shippingInfoValidator = shippingInfoValidator;
        this.productRepository = productRepository;
        this.shippingService = shippingService;
    }

    // 結帳商品的價格快照
    public record PreparedItem(
            String productId,
            String name,
            int unitPrice,
            int quantity, boolean auction
    ) {
        public PreparedItem(String productId, String name, int unitPrice, int quantity) {
            this(productId,name,unitPrice,quantity,false);
        }
    }

    // 單一賣家的訂單金額預覽
    public record PreparedOrder(
            Long sellerId,
            String shippingCode,
            int shippingFee,
            int subtotal,
            int totalAmount,
            List<PreparedItem> items
    ) {
    }

    // 驗證整次結帳內容，計算每位賣家的訂單金額
    // 此方法只讀取資料，不扣庫存，也不建立正式訂單
    // 完整結帳試算：必須驗證配送資料
    public List<PreparedOrder> prepare(
            CreateOrderRequest request,
            Long buyerId) {
            
        return calculate(request, buyerId, true);
    }

    // 即時金額試算：不要求先填完配送資料
    public List<PreparedOrder> estimate(
            CreateOrderRequest request,
            Long buyerId) {
            
        return calculate(request, buyerId, false);
    }

    // 共用商品、庫存、賣家及運費的計算邏輯
    private List<PreparedOrder> calculate(
            CreateOrderRequest request,
            Long buyerId,
            boolean validateShippingInfo) {

        // 第一步：驗證商品、庫存、賣家與配送方式
        validator.validateProducts(request, buyerId);

        List<PreparedOrder> results = new ArrayList<>();

        // 防止同一賣家被拆成多個訂單群組
        Set<Long> checkedSellerIds = new HashSet<>();

        // 第二步：逐一處理每個賣家群組
        for (CreateOrderRequest.Group group : request.groups()) {

            // 新增：檢查收件資訊是否完整
            if (validateShippingInfo) {
                shippingInfoValidator.validate(
                        group.shippingCode(),
                        group.shippingInfo()
                );
            }

            List<PreparedItem> preparedItems = new ArrayList<>();

            Long sellerId = null;
            int subtotal = 0;

            // 第三步：逐件商品計算金額
            for (CreateOrderRequest.Item item : group.items()) {

                // 一律從後端資料庫取得商品資訊
                Product product = productRepository
                        .findById(item.productId())
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "結帳商品資料已變更，請重新整理"));

                // 再次檢查目前讀取到的商品資料
                boolean auction = AuctionCheckout.won(product,buyerId);
                Integer price = auction ? product.getCurrentPrice() : product.getPrice();
                if (product.getSellerId() == null
                        || (auction && (item.quantity()!=1 || request.groups().size()!=1 || group.items().size()!=1))
                        || (!auction && (product.getPrice() == null
                        || product.getPrice() < 0
                        || product.getQuantity() == null
                        || product.getQuantity() < item.quantity()
                        || !"direct".equals(product.getType())
                        || !"selling".equals(product.getStatus())))
                        || !OrderShippingMethods.supports(
                                product.getShipping(),
                                group.shippingCode())) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "結帳商品資料已變更，請重新整理");
                }

                // 不能購買自己的商品
                if (product.getSellerId().equals(buyerId)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "不能購買自己的商品");
                }

                // 確認群組內都是同一位賣家的商品
                if (sellerId == null) {

                    sellerId = product.getSellerId();

                } else if (!sellerId.equals(product.getSellerId())) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品賣家已變更，請重新結帳");
                }

                // 計算單項商品金額並累加
                try {
                    int itemTotal = Math.multiplyExact(
                            price,
                            item.quantity()
                    );

                    subtotal = Math.addExact(
                            subtotal,
                            itemTotal
                    );

                } catch (ArithmeticException ex) {

                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "訂單金額超出允許範圍");
                }

                // 保存商品當下的價格及名稱
                preparedItems.add(new PreparedItem(
                        item.productId(),
                        product.getName(),
                        price,
                        item.quantity(), auction
                ));
            }

            // 同一賣家只能建立一張訂單
            if (!checkedSellerIds.add(sellerId)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "同一位賣家的商品必須合併成一張訂單");
            }

            // 第四步：取得後端儲存的賣家運費
            int shippingFee = shippingService.getShippingFee(
                    sellerId,
                    group.shippingCode()
            );

            // 第五步：計算訂單總金額
            int totalAmount;

            try {
                totalAmount = Math.addExact(
                        subtotal,
                        shippingFee
                );

            } catch (ArithmeticException ex) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "訂單總金額超出允許範圍");
            }

            // 第六步：建立這位賣家的訂單預覽
            results.add(new PreparedOrder(
                    sellerId,
                    group.shippingCode(),
                    shippingFee,
                    subtotal,
                    totalAmount,
                    List.copyOf(preparedItems)
            ));
        }

        return List.copyOf(results);
    }
}
