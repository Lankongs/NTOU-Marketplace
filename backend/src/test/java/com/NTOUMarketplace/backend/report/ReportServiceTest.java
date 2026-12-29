package com.NTOUMarketplace.backend.report;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.moderation.*;
import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.order.OrderItem;
import com.NTOUMarketplace.backend.product.Product;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.mongodb.core.*;
import org.springframework.data.mongodb.core.query.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.NTOUMarketplace.backend.report.Report.Decision.*;

class ReportServiceTest {
    @Test void evidenceRequiresReporterOrCurrentAdminAndMatchingCase() {
        var row = new Report("case", 2, 3, Report.Violation.OTHER, null, "order", "說明", "證據",
                null, Instant.now(), "PENDING", null, null, null, null, List.of("file"));
        var file = new com.NTOUMarketplace.backend.image.PrivateImage("file", "REPORT", "case", 2,
                "image/png", new byte[]{1});
        when(db.findOne(any(Query.class), eq(Report.class))).thenReturn(row);
        when(db.findById("file", com.NTOUMarketplace.backend.image.PrivateImage.class)).thenReturn(file);
        assertThrows(ResponseStatusException.class, () -> service.image(null, "case", "file", false));
        assertEquals(200, service.image(auth, "case", "file", true).getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> service.image(auth, "case", "other", true));

        var reporter = new UsernamePasswordAuthenticationToken("reporter", null, List.of());
        when(members.find("reporter")).thenReturn(Optional.of(new MemberRepository.Member(
                2L, "reporter", "檢舉人", "hash", null, null)));
        assertThrows(ResponseStatusException.class, () -> service.image(reporter, "case", "file", true));
        assertEquals(200, service.image(reporter, "case", "file", false).getStatusCode().value());
        var accused = new UsernamePasswordAuthenticationToken("seller", null, List.of());
        var seller = members.findById(3);
        when(members.find("seller")).thenReturn(seller);
        assertThrows(ResponseStatusException.class, () -> service.image(accused, "case", "file", false));

        when(members.isAdmin(1)).thenReturn(false);
        assertThrows(ResponseStatusException.class, () -> service.image(auth, "case", "file", true));
        verify(db, times(2)).findById("file", com.NTOUMarketplace.backend.image.PrivateImage.class);
    }

    final MongoTemplate db = mock(MongoTemplate.class);
    final MemberRepository members = mock(MemberRepository.class);
    final ReportEligibilityService eligible = new ReportEligibilityService(db);
    final ReportService service = new ReportService(db, members, eligible);
    final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
            "manager", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    @BeforeEach void setup() {
        when(members.find("manager")).thenReturn(Optional.of(new MemberRepository.Member(
                1L, "manager", "管理", "hash", null, null)));
        when(members.isAdmin(1)).thenReturn(true);
        when(members.findById(3)).thenReturn(Optional.of(new MemberRepository.Member(
                3L, "seller", "賣家", "hash", null, null)));
    }

    void reviewed(Report.Decision decision) {
        var row = new Report("case", 2, 3, Report.Violation.OTHER, null, "order", "說明", "證據",
                null, Instant.now(), decision == REJECT ? "REJECTED" : "CONFIRMED", 1L, Instant.now(), decision, "理由");
        when(db.findAndModify(argThat((Query q) -> q != null && "PENDING".equals(q.getQueryObject().get("status"))),
                any(Update.class), any(FindAndModifyOptions.class), eq(Report.class))).thenReturn(row).thenReturn(null);
    }

    @Test void rejectNeverPenalizes() {
        reviewed(REJECT);
        service.review(auth, "case", new ReportService.Review(REJECT, "理由"));
        verify(db, never()).save(any(TradingStatus.class));
        verify(db, never()).insert(any(DisciplinaryAction.class));
        verify(db).insert(any(Notification.class));
    }

    @Test void warningOnlyOnceAndNoAutomaticSuspension() {
        reviewed(WARN);
        var now = Instant.now();
        var old = TradingStatus.active(3).change("WARN",1,"a","理由",now).change("WARN",1,"b","理由",now);
        when(db.findById(3L, TradingStatus.class)).thenReturn(old);
        var body = new ReportService.Review(WARN, "理由");
        service.review(auth, "case", body);
        assertEquals(409, assertThrows(ResponseStatusException.class,
                () -> service.review(auth, "case", body)).getStatusCode().value());
        verify(db).save(argThat((TradingStatus s) -> s.warningCount() == 3 && !s.suspended()));
        verify(db).insert(any(DisciplinaryAction.class));
        verify(db, times(2)).insert(any(Notification.class));
    }

    @Test void manualSuspensionAndVersionedRestore() {
        reviewed(SUSPEND);
        service.review(auth, "case", new ReportService.Review(SUSPEND, "理由"));
        verify(db).save(argThat((TradingStatus s) -> s.suspended() && s.version() == 1));
        when(db.findById(3L, TradingStatus.class)).thenReturn(
                TradingStatus.active(3).change("SUSPEND",1,"case","理由",Instant.now()));
        assertThrows(ResponseStatusException.class, () -> service.restore(auth, 3, new ReportService.Restore("復權",0L)));
        assertFalse(service.restore(auth, 3, new ReportService.Restore("復權",1L)).suspended());
        verify(db,times(2)).insert(any(DisciplinaryAction.class));
    }

    @Test void staleSessionCannotReview() {
        when(members.isAdmin(1)).thenReturn(false);
        assertThrows(ResponseStatusException.class, () -> service.review(auth,"case",new ReportService.Review(WARN,"理由")));
        verifyNoInteractions(db);
    }

    @Test void orderRelationDerivedFromDatabase() {
        Order o = mock(Order.class);
        when(db.findById("o", Order.class)).thenReturn(o);
        when(o.getSellerId()).thenReturn(3L);
        when(o.getBuyerId()).thenReturn(2L);
        assertEquals(3L, eligible.resolve(2,"o",null).other());
        assertEquals(2L, eligible.resolve(3,"o",null).other());
        assertThrows(ResponseStatusException.class, () -> eligible.resolve(9,"o",null));
        assertThrows(ResponseStatusException.class, () -> eligible.resolve(2,"o","p"));
        when(o.getBuyerId()).thenReturn(3L);
        assertThrows(ResponseStatusException.class, () -> eligible.resolve(3,"o",null));
    }

    @Test void delistedAuctionStillAllowsParticipantsOnly() {
        Product p = mock(Product.class);
        when(db.findById("p", Product.class)).thenReturn(p);
        when(p.getType()).thenReturn("auction");
        when(p.getStatus()).thenReturn("delisted");
        when(p.getSellerId()).thenReturn(3L);
        when(p.getParticipantIds()).thenReturn(List.of(2L));
        assertEquals(3, eligible.resolve(2,null,"p").other());
        assertThrows(ResponseStatusException.class, () -> eligible.resolve(4,null,"p"));
        assertThrows(ResponseStatusException.class, () -> eligible.resolve(3,null,"p"));
        when(p.getStatus()).thenReturn("sold");
        when(p.getEndTime()).thenReturn(Instant.now().minusSeconds(20));
        when(p.getHighestBidderId()).thenReturn(2L);
        assertEquals(2, eligible.resolve(3,null,"p").other());
    }

    @Test void relatedProductsSupportsDelistedAndDeletedAuctions() {
        var snapshot = new Report.Snapshot("delisted", null, null, List.of("快照競標品"), 1200, Instant.now(), 4, 2L);
        var r = new Report("c-auc", 2, 3, Report.Violation.SELLER_IMPROPER_DELIST, "p-1", null, "說明", "證據",
                snapshot, Instant.now(), "PENDING", null, null, null, null);
        when(db.findOne(any(Query.class), eq(Report.class))).thenReturn(r);

        Product delisted = mock(Product.class);
        when(delisted.getId()).thenReturn("p-1");
        when(delisted.getName()).thenReturn("二手Switch");
        when(delisted.getType()).thenReturn("auction");
        when(delisted.getStatus()).thenReturn("delisted");
        when(delisted.getSellerId()).thenReturn(3L);
        when(delisted.getCurrentPrice()).thenReturn(1200);
        when(db.findById("p-1", Product.class)).thenReturn(delisted);

        var found = service.relatedProducts("c-auc");
        assertEquals(1, found.size());
        assertFalse(found.get(0).deleted());
        assertEquals("delisted", found.get(0).status());
        assertEquals("二手Switch", found.get(0).name());

        when(db.findById("p-1", Product.class)).thenReturn(null);
        var deletedFallback = service.relatedProducts("c-auc");
        assertEquals(1, deletedFallback.size());
        assertTrue(deletedFallback.get(0).deleted());
        assertEquals("快照競標品", deletedFallback.get(0).name());
        assertEquals(1200, deletedFallback.get(0).currentPrice());
    }

    @Test void relatedProductsSupportsOrderItemsWithMissingProductFallback() {
        var r = new Report("c-ord", 2, 3, Report.Violation.SELLER_NON_DELIVERY, null, "o-1", "說明", "證據",
                null, Instant.now(), "PENDING", null, null, null, null);
        when(db.findOne(any(Query.class), eq(Report.class))).thenReturn(r);

        Order order = mock(Order.class);
        when(order.getSellerId()).thenReturn(3L);
        OrderItem liveItem = new OrderItem("p-live", "藍色", "課本", "/api/products/images/1", 300, 1);
        OrderItem goneItem = new OrderItem("p-gone", "黑色", "耳機", "/api/products/images/2", 500, 2);
        when(order.getItems()).thenReturn(List.of(liveItem, goneItem));
        when(db.findById("o-1", Order.class)).thenReturn(order);

        Product live = mock(Product.class);
        when(live.getId()).thenReturn("p-live");
        when(live.getName()).thenReturn("課本");
        when(live.getType()).thenReturn("direct");
        when(live.getStatus()).thenReturn("selling");
        when(live.getSellerId()).thenReturn(3L);
        when(live.getPrice()).thenReturn(350);
        when(db.findById("p-live", Product.class)).thenReturn(live);
        when(db.findById("p-gone", Product.class)).thenReturn(null);

        var items = service.relatedProducts("c-ord");
        assertEquals(2, items.size());
        assertFalse(items.get(0).deleted());
        assertEquals(300, items.get(0).orderUnitPrice());
        assertEquals(1, items.get(0).orderQuantity());
        assertTrue(items.get(1).deleted());
        assertEquals("耳機", items.get(1).name());
        assertEquals(2, items.get(1).orderQuantity());
    }
}
