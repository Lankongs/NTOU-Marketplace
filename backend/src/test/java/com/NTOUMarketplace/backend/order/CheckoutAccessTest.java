package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.moderation.TradingStatus;
import com.NTOUMarketplace.backend.product.AuctionAward;
import com.NTOUMarketplace.backend.product.Product;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CheckoutAccessTest {
    private final MongoTemplate db = mock(MongoTemplate.class);
    private final MemberRepository members = spy(new MemberRepository(db));
    private final Instant cutoff = Instant.parse("2026-12-01T00:00:00Z");
    private final CreateOrderRequest.Item item = new CreateOrderRequest.Item("p", 1);
    private final CreateOrderRequest.Group group = new CreateOrderRequest.Group(List.of(item), "meet", Map.of());
    private final CreateOrderRequest request = new CreateOrderRequest(List.of(group));

    private Product fixture() {
        for (long id : new long[]{1L, 2L}) {
            doReturn(true).when(members).isSuspended(id);
            when(db.findById(id, TradingStatus.class)).thenReturn(
                    TradingStatus.active(id).change("SUSPEND", 3L, "r", "test", cutoff));
        }
        award(cutoff.minusMillis(1), null);
        Product p = mock(Product.class);
        when(db.findById("p", Product.class)).thenReturn(p);
        when(p.getId()).thenReturn("p");
        when(p.getType()).thenReturn("auction");
        when(p.getStatus()).thenReturn("sold");
        when(p.getHighestBidderId()).thenReturn(1L);
        when(p.getSellerId()).thenReturn(2L);
        when(p.getCurrentPrice()).thenReturn(120);
        return p;
    }

    private void award(Instant time, String order) {
        when(db.findById("p", AuctionAward.class)).thenReturn(
                new AuctionAward("p", 1L, 2L, 120, time, order, false));
    }

    private void denied(CreateOrderRequest value) {
        for (boolean write : new boolean[]{false, true}) {
            var ex = assertThrows(ResponseStatusException.class,
                    () -> CheckoutAccess.check(members, value, 1L, 1L, write));
            assertEquals(403, ex.getStatusCode().value());
        }
    }

    @Test void priorAwardAllowedForBothParties() {
        fixture();
        for (long id : new long[]{1L, 2L}) {
            CheckoutAccess.check(members, request, 1L, id, false);
            CheckoutAccess.check(members, request, 1L, id, true);
        }
    }

    @Test void rejectMissingEqualOrLaterAwardTime() {
        fixture();
        award(null, null);
        denied(request);
        award(cutoff, null);
        denied(request);
        award(cutoff.plusMillis(1), null);
        denied(request);
    }

    @Test void rejectMissingOrUsedAward() {
        Product p = fixture();
        when(p.isAuctionOrdered()).thenReturn(true);
        denied(request);
        when(p.isAuctionOrdered()).thenReturn(false);
        award(cutoff.minusSeconds(1), "existing");
        denied(request);
        when(db.findById("p", AuctionAward.class)).thenReturn(null);
        denied(request);
    }

    @Test void rejectWrongWinnerPriceAndDirectProduct() {
        Product p = fixture();
        when(db.findById("p", AuctionAward.class)).thenReturn(
                new AuctionAward("p", 9L, 2L, 120, cutoff.minusSeconds(1), null, false));
        denied(request);
        award(cutoff.minusSeconds(1), null);
        when(p.getCurrentPrice()).thenReturn(121);
        denied(request);
        when(p.getCurrentPrice()).thenReturn(120);
        when(p.getType()).thenReturn("direct");
        denied(request);
    }

    @Test void rejectMixedCheckoutAndExtraQuantity() {
        fixture();
        denied(new CreateOrderRequest(List.of(group, group)));
        denied(new CreateOrderRequest(List.of(new CreateOrderRequest.Group(
                List.of(item, new CreateOrderRequest.Item("direct", 1)), "meet", Map.of()))));
        denied(new CreateOrderRequest(List.of(new CreateOrderRequest.Group(
                List.of(new CreateOrderRequest.Item("p", 2)), "meet", Map.of()))));
    }

    @Test void activeMemberKeepsOrdinaryGuard() {
        MemberRepository active = mock(MemberRepository.class);
        CheckoutAccess.check(active, request, 1L, 1L, false);
        verify(active, never()).requireTrading(1L);
        CheckoutAccess.check(active, request, 1L, 1L, true);
        verify(active).requireTrading(1L);
    }
}
