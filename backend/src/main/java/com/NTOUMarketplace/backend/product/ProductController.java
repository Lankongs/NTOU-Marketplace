
package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import com.NTOUMarketplace.backend.auth.MemberRepository;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductService productService;
    private final ProductDeletionService productDeletionService;
    private final AuctionService auctionService;
    private final AuctionStreamService auctionStreamService;
    private final DirectProductStreamService directProductStreamService;
    private final ProductCatalogStreamService productCatalogStreamService;
    private final MemberRepository members;
    private final ProductCategories productCategories;

    public ProductController(
        ProductService productService,
        ProductDeletionService productDeletionService,
        AuctionService auctionService,
        AuctionStreamService auctionStreamService,
        DirectProductStreamService directProductStreamService,
        ProductCatalogStreamService productCatalogStreamService,
        MemberRepository members,
        ProductCategories productCategories) {
        this.productService = productService;
        this.productDeletionService = productDeletionService;
        this.auctionService = auctionService;
        this.auctionStreamService = auctionStreamService;
        this.directProductStreamService = directProductStreamService;
        this.productCatalogStreamService = productCatalogStreamService;
        this.members = members;
        this.productCategories = productCategories;
    }

    public record CreateProductRequest(
        String type,
        String name,
        String desc,
        List<String> shipping,
        String image,
        List<String> tags,
        String status,
        Integer price,
        Integer quantity,
        Integer startPrice,
        Integer bidIncrement,
        Instant endTime,
        Integer restrictedMinutes,
        List<String> additionalImages
    ) {
        public CreateProductRequest(String type, String name, String desc, List<String> shipping, String image,
                List<String> tags, String status, Integer price, Integer quantity, Integer startPrice, Integer bidIncrement,
                Instant endTime, Integer restrictedMinutes) {
            this(type, name, desc, shipping, image, tags, status, price, quantity, startPrice, bidIncrement,
                    endTime, restrictedMinutes, null);
        }
    }

    public record UpdateProductRequest(
        String name,
        String desc,
        List<String> shipping,
        String image,
        List<String> tags,
        Integer price,
        Integer quantity,
        Integer startPrice,
        Integer bidIncrement,
        Instant endTime,
        Integer restrictedMinutes,
        List<String> additionalImages
    ) {}

    public record PlaceBidRequest(Integer amount) {}

    @PostMapping
    public ResponseEntity<Product> createProduct(
            @RequestBody CreateProductRequest body,
            Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        var member = members.find(auth.getName()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "會員已不存在，請重新登入。"));

        Product created = productService.createProduct(
            member.id(),
            body.type(),
            body.name(),
            body.desc(),
            body.shipping(),
            body.image(),
            body.tags(),
            body.price(),
            body.quantity(),
            body.startPrice(),
            body.bidIncrement(),
            body.endTime(),
            body.restrictedMinutes(),
            body.additionalImages()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/{id}/republish")
    public ResponseEntity<Product> republish(@PathVariable String id, @RequestBody CreateProductRequest body,
                                             Authentication auth) {
        var member = members.find(auth.getName()).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (members.isAdmin(member.id())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return ResponseEntity.status(HttpStatus.CREATED).body(productService.republish(id, member.id(), body));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Product> updateProduct(
            @PathVariable String id,
            @RequestBody UpdateProductRequest body,
            Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        var member = members.find(auth.getName()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "會員已不存在，請重新登入。"));

        Product updated = productService.updateProduct(
            id,
            member.id(),
            body.name(),
            body.desc(),
            body.shipping(),
            body.image(),
            body.tags(),
            body.price(),
            body.quantity(),
            body.startPrice(),
            body.bidIncrement(),
            body.endTime(),
            body.restrictedMinutes(),
            body.additionalImages()
        );
        return ResponseEntity.ok(updated);
    }

    @GetMapping
    public List<ProductSummaryView> getProducts(
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String type,
        @RequestParam(required = false) String tag,
        @RequestParam(required = false) String sort,
        @RequestParam(required = false) String status
        ) {
            return productService.searchProducts(
                keyword, type, tag, sort, status
            ).stream().map(ProductSummaryView::from).toList();
        }

    @GetMapping("/mine")
    public List<Product> getMyProducts(Authentication auth) {

        // 取得目前登入的會員 ID
        var member = members.find(auth.getName()).orElseThrow();

        // 只查詢屬於目前登入會員的商品
        return productService.getProductsBySellerId(member.id());
    }

    private String sellerName(Product product) {
        if (product.getSellerId() == null) return null;
        return members.findById(product.getSellerId()).map(MemberRepository.Member::displayName).orElse(null);
    }

    @GetMapping("/categories")
    public List<String> getCategories() {
        return productCategories.getCategories();
    }

    @GetMapping("/{id}")
    public ProductDetailView getProductById(
            @PathVariable String id,
            Authentication auth) {
        Long requesterId = resolveOptionalMemberId(auth);
        Product product = productService.getProductById(id, requesterId);
        product = auctionService.settleIfExpired(product);
        return ProductDetailView.from(product, requesterId, Instant.now(), sellerName(product));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamCatalog() {
        return productCatalogStreamService.subscribe();
    }

    @GetMapping(value = "/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamProduct(@PathVariable String id, Authentication auth) {
        Long requesterId = resolveOptionalMemberId(auth);
        Product product = productService.getProductById(id, requesterId);
        if ("auction".equals(product.getType())) {
            product = auctionService.settleIfExpired(product);
            return auctionStreamService.subscribe(product);
        }
        if ("direct".equals(product.getType())) {
            return directProductStreamService.subscribe(product);
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "此商品類型不支援即時串流。");
    }

    @PostMapping("/{id}/bids")
    public ResponseEntity<ProductDetailView> placeBid(
            @PathVariable String id,
            @RequestBody PlaceBidRequest body,
            Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        var member = members.find(auth.getName()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "會員已不存在，請重新登入。"));

        // 每次重新進入 Spring 交易代理，重新取得商品、價格與停權狀態。
        Product updated = BidRetry.execute(() -> auctionService.placeBid(
            id,
            member.id(),
            body != null ? body.amount() : null
        ));
        return ResponseEntity.ok(ProductDetailView.from(updated, member.id(), Instant.now(), sellerName(updated)));
    }

    //PATCH /api/products/{id}/delist：下架商品。
    @PatchMapping("/{id}/delist")
    public ResponseEntity<Product> delistProduct(
            @PathVariable String id,
            Authentication auth) {

        var member = members.find(auth.getName()).orElseThrow();

        Product product = productService.changeStatus(
            id, member.id(), "selling", "delisted"
        );

        return ResponseEntity.ok(product);
    }

    //PATCH /api/products/{id}/relist：重新上架商品。
    @PatchMapping("/{id}/relist")
    public ResponseEntity<Product> relistProduct(
            @PathVariable String id,
            Authentication auth) {

        var member = members.find(auth.getName()).orElseThrow();

        Product product = productService.changeStatus(
            id, member.id(), "delisted", "selling"
        );

        return ResponseEntity.ok(product);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteProduct(
            @PathVariable String id,
            Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        var member = members.find(auth.getName()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "會員已不存在，請重新登入。"));

        productDeletionService.deleteProduct(id, member.id());
        return ResponseEntity.noContent().build();
    }

    private Long resolveOptionalMemberId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        return members.find(auth.getName()).map(MemberRepository.Member::id).orElse(null);
    }

}
