package com.NTOUMarketplace.backend.report;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.moderation.*;
import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.order.Order;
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
}
