package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.moderation.TradingStatus;
import com.NTOUMarketplace.backend.product.AuctionAward;
import com.NTOUMarketplace.backend.product.Product;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/auction-awards")
public class AwardCheckout {
    private final MongoTemplate db;
    private final MemberRepository members;
    private final SellerShippingSettingsService shipping;
    private final OrderShippingInfoValidator validator;

    public AwardCheckout(MongoTemplate db, MemberRepository members, SellerShippingSettingsService shipping,
            OrderShippingInfoValidator validator) {
        this.db = db;
        this.members = members;
        this.shipping = shipping;
        this.validator = validator;
    }

    public record Request(@NotBlank String shippingCode, @NotNull @Size(max=5) Map<String,String> shippingInfo,
            @NotNull @Min(0) Integer confirmedShippingFee, @NotNull @Min(0) Integer confirmedUnitPrice) {}
    public record Quote(String name, int price, Map<String,Integer> fees, String orderId) {}

    private AuctionAward award(String id, long buyer) {
        var a = db.findById(id, AuctionAward.class);
        if (a == null || a.buyerId() != buyer) throw new ResponseStatusException(NOT_FOUND, "無此得標資格");
        return a;
    }

    private Product product(AuctionAward a) {
        Product p = db.findById(a.id(), Product.class);
        if (p == null || !"auction".equals(p.getType()) || !"sold".equals(p.getStatus())
                || !Objects.equals(p.getSellerId(), a.sellerId()) || !Objects.equals(p.getHighestBidderId(), a.buyerId())
                || !Objects.equals(p.getCurrentPrice(), a.price()) || a.awardedAt() == null)
            throw new ResponseStatusException(CONFLICT, "得標紀錄不符");
        return p;
    }

    @GetMapping("/{id}")
    public Quote quote(Authentication auth, @PathVariable String id) {
        var a = award(id, members.find(auth.getName()).orElseThrow().id());
        var p = product(a);
        Map<String,Integer> options = new LinkedHashMap<>();
        shipping.getFees(a.sellerId()).forEach((code, fee) -> {
            if (fee != null && fee >= 0 && OrderShippingMethods.supports(p.getShipping(), code)) options.put(code, fee);
        });
        return new Quote(p.getName(), a.price(), options, a.orderId());
    }

    private void requirePriorAward(long member, AuctionAward a) {
        var state = db.findById(member, TradingStatus.class);
        if (state != null && state.suspended() &&
                (state.suspendedAt() == null || !a.awardedAt().isBefore(state.suspendedAt()))) {
            throw new ResponseStatusException(FORBIDDEN, "非停權前成立的得標資格");
        }
    }

    @Transactional(transactionManager="mongoTransactionManager")
    @PostMapping("/{id}/orders")
    public Order checkout(Authentication auth, @PathVariable String id, @Valid @RequestBody Request request) {
        var buyer = members.find(auth.getName()).orElseThrow(() -> new ResponseStatusException(UNAUTHORIZED));
        var a = award(id, buyer.id());
        if (a.orderId() != null) throw new ResponseStatusException(CONFLICT, "已建立得標訂單");
        var p = product(a);
        requirePriorAward(a.buyerId(), a);
        requirePriorAward(a.sellerId(), a);
        var seller = members.findById(a.sellerId()).orElseThrow(() -> new ResponseStatusException(CONFLICT));
        String code = request.shippingCode();
        validator.validate(code, request.shippingInfo());
        if (!OrderShippingMethods.supports(p.getShipping(), code))
            throw new ResponseStatusException(BAD_REQUEST, "不支援此配送方式");
        int fee = shipping.getShippingFee(a.sellerId(), code);
        if (a.price() != request.confirmedUnitPrice() || fee != request.confirmedShippingFee()
                || (long) a.price() + fee > Integer.MAX_VALUE)
            throw new ResponseStatusException(CONFLICT, "請重新確認得標價格及運費");
        var item = new OrderItem(p.getId(), null, p.getName(), p.getImage(), a.price(), 1);
        var order = Order.createProcessing(buyer.id(), seller.id(), buyer.displayName(), seller.displayName(),
                List.of(item), code, request.shippingInfo(), fee, a.price(), a.price() + fee);
        order.linkAward(a.id());
        order.markInventoryAdjusted();
        db.insert(order);
        var result = db.updateFirst(query(where("_id").is(a.id()).and("orderId").is(null)
                .and("buyerId").is(buyer.id())), new Update().set("orderId", order.getId()), AuctionAward.class);
        if (result.getModifiedCount() != 1) throw new ResponseStatusException(CONFLICT, "資格已使用");
        var productClaim = db.updateFirst(query(where("_id").is(p.getId()).and("auctionOrdered").ne(true)),
                new Update().set("auctionOrdered", true), Product.class);
        if (productClaim.getModifiedCount() != 1) throw new ResponseStatusException(CONFLICT, "得標商品已下單");
        db.insert(OrderNotificationOutbox.create(order.getId(), seller.id(), p.getId(), p.getName()));
        return order;
    }
}
