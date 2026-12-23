
package com.NTOUMarketplace.backend.cart;

import java.util.ArrayList;
import java.util.Objects;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductRepository;
import com.NTOUMarketplace.backend.auth.MemberRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CartService {

    private final CartRepository cartRepository;
    private final ProductRepository productRepository;
    private final MemberRepository memberRepository;

    // 使用建構子取得資料庫操作物件
    public CartService(
            CartRepository cartRepository,
            ProductRepository productRepository,
            MemberRepository memberRepository) {

        this.cartRepository = cartRepository;
        this.productRepository = productRepository;
        this.memberRepository = memberRepository;
    }


    // ========================================
    // 取得會員的購物車
    // ========================================
    public Cart getCart(Long userId) {

        validateUserId(userId);

        return cartRepository.findByUserId(userId)
                .orElseGet(() -> new Cart(userId));
    }

    // ========================================
    // 加入商品到購物車
    // ========================================
    public Cart addItem(
            Long userId,
            String productId,
            Integer quantity) {

        validateUserId(userId);

        // 先檢查商品是否可以購買
        Product product = validateProduct(userId, productId);

        if (quantity == null || quantity < 1) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "購買數量必須大於 0");
        }

        // 取得會員目前的購物車
        Cart cart = getCart(userId);

        if (cart.getItems() == null) {
            cart.setItems(new ArrayList<>());
        }

        // 檢查購物車是否已經有相同商品
        for (CartItem item : cart.getItems()) {

            if (productId.equals(item.getProductId())
                    && "default".equals(item.getVariant())) {

                // 重複加入時累加數量
                long newQuantity =
                        (long) item.getQuantity() + quantity;

                validateStock(product, newQuantity);

                item.setQuantity((int) newQuantity);

                return cartRepository.save(cart);
            }
        }

        // 第一次加入商品
        validateStock(product, quantity);

        CartItem newItem = new CartItem(
                productId,
                "default",
                quantity
        );

        cart.getItems().add(newItem);

        return cartRepository.save(cart);
    }

    // ========================================
    // 修改購物車商品數量
    // ========================================
    public Cart updateQuantity(
            Long userId,
            String productId,
            Integer quantity) {

        validateUserId(userId);

        if (quantity == null || quantity < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "商品數量不可小於 0");
        }

        // 數量為 0 代表移除商品
        if (quantity == 0) {
            return removeItem(userId, productId);
        }

        Product product = validateProduct(userId, productId);
        validateStock(product, quantity);

        Cart cart = findExistingCart(userId);

        for (CartItem item : cart.getItems()) {

            if (productId.equals(item.getProductId())
                    && "default".equals(item.getVariant())) {

                item.setQuantity(quantity);

                return cartRepository.save(cart);
            }
        }

        throw new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "商品不在購物車中");
    }

    // ========================================
    // 刪除購物車商品
    // ========================================
    public Cart removeItem(Long userId, String productId) {

        validateUserId(userId);

        Cart cart = findExistingCart(userId);

        boolean removed = cart.getItems().removeIf(
                item -> productId.equals(item.getProductId())
                        && "default".equals(item.getVariant())
        );

        if (!removed) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "商品不在購物車中");
        }

        return cartRepository.save(cart);
    }

    // ========================================
    // 取得已存在的購物車
    // ========================================
    private Cart findExistingCart(Long userId) {

        return cartRepository.findByUserId(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "找不到購物車"));
    }

    // ========================================
    // 驗證會員 ID
    // ========================================
    private void validateUserId(Long userId) {

        if (userId == null || userId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入");
        }
    }

    // ========================================
    // 驗證商品狀態
    // ========================================
    private Product validateProduct(
            Long userId,
            String productId) {

        if (productId == null || productId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "商品 ID 不正確");
        }

        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "商品不存在"));

        if (!"direct".equals(product.getType())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "競標商品不可加入購物車");
        }

        if (!"selling".equals(product.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "商品目前沒有販售");
        }

        if (product.getSellerId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "商品缺少賣家資訊");
        }

        if (memberRepository.isSuspended(userId) || memberRepository.isSuspended(product.getSellerId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "目前無法新增此交易");
        }
        if (Objects.equals(userId, product.getSellerId())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "不能購買自己刊登的商品");
        }

        if (product.getPrice() == null
                || product.getPrice() < 0) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "商品價格不正確");
        }

        return product;
    }

    // ========================================
    // 驗證商品庫存
    // ========================================
    private void validateStock(
            Product product,
            long quantity) {

        if (product.getQuantity() == null
                || quantity > product.getQuantity()) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "商品庫存不足");
        }
    }


    // ========================================
    // 取得購物車畫面需要的完整商品資訊
    // ========================================
    public CartDetailsView getCartDetails(Long userId) {

        Cart cart = getCart(userId);

        List<CartItem> cartItems = cart.getItems() == null
                ? List.of()
                : cart.getItems();

        // 收集購物車中的商品 ID
        List<String> productIds = cartItems.stream()
                .map(CartItem::getProductId)
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();

        // 一次查詢所有商品，避免逐筆查詢資料庫
        Map<String, Product> products = new HashMap<>();

        for (Product product : productRepository.findAllById(productIds)) {
            products.put(product.getId(), product);
        }

        List<CartDetailsView.Item> result = new ArrayList<>();
        // 避免同一個賣家的多件商品重複查詢會員資料
        Map<Long, String> sellerNameCache = new HashMap<>();

        for (CartItem item : cartItems) {

            Product product = products.get(item.getProductId());

            // 商品已從資料庫消失
            if (product == null) {
                result.add(new CartDetailsView.Item(
                        item.getProductId(),
                        item.getVariant(),
                        item.getQuantity(),
                        "商品已不存在",
                        "",
                        null,
                        0,
                        null,
                        "missing",
                        null,
                        "賣家資訊待補",
                        List.of(),
                        false,
                        "商品資訊已失效"
                ));
                continue;
            }

            int stock = product.getQuantity() == null
                    ? 0
                    : Math.max(0, product.getQuantity());

            // 檢查目前是否仍可購買
            String reason = null;

            if (!"direct".equals(product.getType())) {
                reason = "非直購商品";
            } else if (!"selling".equals(product.getStatus())) {
                reason = "商品已下架或售出";
            } else if (stock == 0) {
                reason = "商品已售完";
            } else if (Objects.equals(userId, product.getSellerId())) {
                reason = "不能購買自己的商品";
            } else if (product.getSellerId() == null) {
                reason = "賣家資訊不完整";
            } else if (memberRepository.isSuspended(userId) || memberRepository.isSuspended(product.getSellerId())) {
                reason = "交易權限暫停";
            } else if (product.getPrice() == null
                    || product.getPrice() < 0) {
                reason = "商品價格不正確";
            }
         
            Long sellerId = product.getSellerId();
            // 從會員資料取得賣家的真正顯示名稱
            String sellerName = sellerId == null
                    ? "賣家資訊待補"
                    : sellerNameCache.computeIfAbsent(
                            sellerId,
                            id -> memberRepository.findById(id)
                                    .map(member -> {
                                        String name = member.displayName();
                                    
                                        // 沒有顯示名稱時，改用會員帳號
                                        if (name == null || name.isBlank()) {
                                            name = member.account();
                                        }
                                    
                                        return name;
                                    })
                                    .filter(name -> name != null && !name.isBlank())
                                    .orElse("賣家資訊待補")
                    );
                

            result.add(new CartDetailsView.Item(
                    item.getProductId(),
                    item.getVariant(),
                    item.getQuantity(),
                    product.getName(),
                    product.getImage(),
                    product.getPrice(),
                    stock,
                    product.getType(),
                    product.getStatus(),
                    sellerId,
                    sellerName,
                    product.getShipping() == null
                            ? List.of()
                            : product.getShipping(),
                    reason == null,
                    reason
            ));
        }

        return new CartDetailsView(
                cart.getId(),
                userId,
                result
        );
    }

}
