package com.NTOUMarketplace.backend.review;

import com.NTOUMarketplace.backend.order.*;
import com.NTOUMarketplace.backend.product.*;
import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.review.Review.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReviewServiceTest {
    private final OrderRepository orders = mock(OrderRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final ReviewRepository repo = mock(ReviewRepository.class);
    private final NotificationService alerts = mock(NotificationService.class);
    private final ReviewService service = new ReviewService(orders, products, repo, alerts);
    private final Order order = mock(Order.class);
    private final Input peer = new Input(null,5,"交易順利",List.of());
    private final Input item = new Input("book",4,"保存良好",List.of("符合描述"));

    @BeforeEach void setup() {
        when(order.getBuyerId()).thenReturn(1L);
        when(order.getSellerId()).thenReturn(2L);
        when(order.getStatus()).thenReturn("completed");
        when(order.getCompletedAt()).thenReturn(Instant.now().minusSeconds(10));
        when(order.getId()).thenReturn("o");
        var book = new OrderItem("book", "A","課本",null,50,3);
        when(order.getItems()).thenReturn(List.of(book,book));
        when(orders.findVisibleOrderById("o",1L)).thenReturn(Optional.of(order));
        when(orders.findVisibleOrderById("o",2L)).thenReturn(Optional.of(order));
        when(repo.insert(any(Review.class))).thenAnswer(i -> i.getArgument(0));
        when(repo.save(any(Review.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test void deadlineExclusive() {
        Instant done = order.getCompletedAt();
        assertTrue(ReviewService.eligible(order,done));
        assertTrue(ReviewService.eligible(order,done.plus(Duration.ofDays(30)).minusMillis(1)));
        assertFalse(ReviewService.eligible(order,done.plus(Duration.ofDays(30))));
        when(order.getStatus()).thenReturn("cancelled");
        assertFalse(ReviewService.eligible(order,done));
    }

    @Test void oneRatingPerProductAndOnePerSeller() {
        var pen = new OrderItem("pen",null,"筆",null,10,2);
        var book = order.getItems().get(0);
        when(order.getItems()).thenReturn(List.of(book,book,pen));
        var review = service.submit("o",1L,"陳小明",new Form(null,List.of(item,new Input("pen",3,"",null),peer)));
        assertEquals(3,review.entries().size());
        assertEquals("SELLER",review.role());
        assertEquals("陳＊＊",review.alias());
        assertEquals(2L,review.recipient());
        when(repo.forProduct("book")).thenReturn(List.of(review));
        assertEquals(1,service.product("book").size());
        when(repo.findByRecipientOrderByCreatedAtDesc(2L)).thenReturn(List.of(review));
        assertEquals(5,service.user(2L).get(0).entry().rating());
    }

    @Test void sellerOnlyRatesBuyer() {
        var saved = service.submit("o",2L,"乙",new Form(null,List.of(peer)));
        assertEquals("BUYER",saved.role());
        assertEquals(1L,saved.recipient());
        verify(alerts).createNotification(eq(1L),eq("REVIEW_RECEIVED"),anyString(),anyString(),anyString(),anyString());
    }

    @Test void auctionDoesNotRequireProductRating() {
        Product product = mock(Product.class);
        when(product.getType()).thenReturn("auction");
        when(product.getId()).thenReturn("book");
        when(products.findAllById(any())).thenReturn(List.of(product));
        var saved = service.submit("o",1L,"甲",new Form(null,List.of(peer)));
        assertEquals(1,saved.entries().size());
        assertEquals("SELLER",saved.role());
    }

    @Test void rejectOutsiderIncompleteExpiredAndSelf() {
        Form form = new Form(null,List.of(item,peer));
        assertThrows(ResponseStatusException.class, () -> service.submit("o",3L,"丙",form));
        when(order.getStatus()).thenReturn("processing");
        assertThrows(ResponseStatusException.class, () -> service.submit("o",1L,"甲",form));
        when(order.getStatus()).thenReturn("completed");
        when(order.getCompletedAt()).thenReturn(Instant.now().minus(Duration.ofDays(31)));
        assertThrows(ResponseStatusException.class, () -> service.submit("o",1L,"甲",form));
        when(order.getSellerId()).thenReturn(1L);
        assertThrows(ResponseStatusException.class, () -> service.submit("o",1L,"甲",form));
        verify(repo,never()).insert(any(Review.class));
    }

    @Test void validateFieldsAndTarget() {
        for (Input bad : List.of(new Input("other",5,"",null), new Input("book",0,"",null),
                new Input("book",6,"",null), new Input("book",5,"a".repeat(501),null),
                new Input("book",4,"",List.of("無效")),new Input("book",5,"",ReviewService.PRODUCT))) {
            assertThrows(ResponseStatusException.class, () -> service.submit("o",1L,"甲",new Form(null,List.of(bad,peer))));
        }
    }

    @Test void repeatedEditsKeepTimeAndRejectStaleVersion() {
        Instant created = Instant.now().minus(Duration.ofDays(10));
        when(order.getCompletedAt()).thenReturn(created.minusSeconds(1));
        for (long v=0;v<3;v++) {
            Review old = new Review("o:1",v,"o",1L,2L,"SELLER","甲＊＊",created,null,List.of());
            when(repo.findById("o:1")).thenReturn(Optional.of(old));
            var next = service.submit("o",1L,"甲",new Form(v,List.of(item,peer)));
            assertEquals(created,next.createdAt());
            assertNotNull(next.updatedAt());
            assertThrows(ResponseStatusException.class, () -> service.submit("o",1L,"甲",new Form(null,List.of(item,peer))));
        }
        verifyNoInteractions(alerts);
    }
}
