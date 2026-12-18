package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.product.*;
import com.NTOUMarketplace.backend.cart.CartOrderSyncService;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuctionCheckoutTest {
    private final Product p = mock(Product.class);
    private final ProductRepository repo = mock(ProductRepository.class);
    private final OrderCheckoutValidator validator = new OrderCheckoutValidator(repo);
    private final OrderCheckoutPreparationService preparation = new OrderCheckoutPreparationService(
        validator,mock(OrderShippingInfoValidator.class),repo,mock(SellerShippingSettingsService.class));

    AuctionCheckoutTest() {
        when(repo.findById("a")).thenReturn(Optional.of(p));
        when(p.getType()).thenReturn("auction");
        when(p.getName()).thenReturn("書");
        when(p.getSellerId()).thenReturn(20L);
        when(p.getHighestBidderId()).thenReturn(10L);
        when(p.getCurrentPrice()).thenReturn(350);
        when(p.getStatus()).thenReturn("sold");
        when(p.getShipping()).thenReturn(List.of("meet"));
    }

    private CreateOrderRequest request(int qty) {
        return new CreateOrderRequest(List.of(new CreateOrderRequest.Group(
            List.of(new CreateOrderRequest.Item("a",qty,350)),"meet",Map.of(),0)));
    }

    @Test void onlyWinnerAfterSettlement() {
        assertThrows(ResponseStatusException.class,()->preparation.estimate(request(1),11L));
        when(p.getStatus()).thenReturn("selling");
        assertThrows(ResponseStatusException.class,()->preparation.estimate(request(1),10L));
    }

    @Test void rejectDuplicateAndMixedCheckout() {
        assertThrows(ResponseStatusException.class,()->preparation.estimate(request(2),10L));
        var group = request(1).groups().get(0);
        var mixed = new CreateOrderRequest(List.of(group,group));
        assertThrows(ResponseStatusException.class,()->preparation.estimate(mixed,10L));
        when(p.isAuctionOrdered()).thenReturn(true);
        assertThrows(ResponseStatusException.class,()->preparation.estimate(request(1),10L));
    }

    @Test void winningPriceAndNoCart() {
        var stock = mock(OrderInventoryService.class);
        var orders = mock(OrderRepository.class);
        var submissions = mock(OrderSubmissionService.class);
        var saved = mock(OrderSubmissionRepository.class);
        var events = mock(OrderNotificationOutboxRepository.class);
        var cart = mock(CartOrderSyncService.class);
        var service = new OrderCreationService(preparation,stock,orders,mock(MemberRepository.class),
                submissions,saved,events,cart);
        String key = UUID.randomUUID().toString();
        when(submissions.reserve(10L,key)).thenReturn(OrderSubmission.create(10L,key));
        when(saved.save(any(OrderSubmission.class))).thenAnswer(i->i.getArgument(0));
        when(events.insert(any(OrderNotificationOutbox.class))).thenAnswer(i->i.getArgument(0));
        when(stock.claimAuction("a",10L,350)).thenReturn(p);
        when(orders.save(any(Order.class))).thenAnswer(i->{
            Order o = i.getArgument(0);
            org.springframework.test.util.ReflectionTestUtils.setField(o,"id","order1");
            return o;
        });
        var item = service.createOrders(request(1),10L,"甲",key).get(0).getItems().get(0);
        assertTrue(item.isAuction());
        assertEquals(350,item.getUnitPrice());
        verify(stock).claimAuction("a",10L,350);
        // 得標結帳後須連結正式訂單，且不能有其他庫存操作。
        verify(stock).markAwardOrdered("a",10L,"order1");
        verifyNoMoreInteractions(stock);
        verifyNoInteractions(cart);
    }
}
