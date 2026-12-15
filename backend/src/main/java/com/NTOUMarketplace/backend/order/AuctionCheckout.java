package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.product.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
public class AuctionCheckout {
    private final MemberRepository members;
    private final ProductRepository products;
    private final SellerShippingSettingsService shipping;

    public AuctionCheckout(MemberRepository members, ProductRepository products, SellerShippingSettingsService shipping) {
        this.members = members;
        this.products = products;
        this.shipping = shipping;
    }

    static boolean won(Product p, Long buyer) {
        return "auction".equals(p.getType()) && "sold".equals(p.getStatus())
            && p.getSellerId() != null && buyer != null && buyer.equals(p.getHighestBidderId()) && !buyer.equals(p.getSellerId())
            && p.getCurrentPrice() != null && p.getCurrentPrice() >= 0 && !p.isAuctionOrdered();
    }

    record Selection(String productId, Long sellerId, String sellerName, String name, String image,
                     int quantity, int price, List<String> shippingMethods) {}

    @GetMapping("/api/orders/auction/{id}")
    public Map<String,Object> selection(@PathVariable String id, Authentication auth) {
        var buyer = members.find(auth.getName()).orElseThrow(() -> new ResponseStatusException(UNAUTHORIZED));
        var p = products.findById(id).filter(v -> won(v,buyer.id()))
            .orElseThrow(() -> new ResponseStatusException(CONFLICT,"尚未得標或已下單"));
        var methods = List.of("meet","seven","family","post").stream()
            .filter(code -> OrderShippingMethods.supports(p.getShipping(),code)).toList();
        var item = new Selection(id,p.getSellerId(),members.findById(p.getSellerId()).map(MemberRepository.Member::displayName).orElse("賣家"),p.getName(),p.getImage(),1,p.getCurrentPrice(),methods);
        return Map.of("items",List.of(item),"sellerFees",Map.of(p.getSellerId(),shipping.getFees(p.getSellerId())));
    }
}
