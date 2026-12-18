package com.NTOUMarketplace.backend.order;

import java.time.Duration;
import java.time.Instant;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.web.server.ResponseStatusException;
import com.NTOUMarketplace.backend.report.Report;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class ReceiptFlowTest {
    private final MongoTemplate db = mock(MongoTemplate.class);
    private final OrderStatusService service = new OrderStatusService(db);
    private final OrderStatusNotifications events = mock(OrderStatusNotifications.class);
    private final Order order = mock(Order.class);

    @Test void sellerStartsOneSevenDayTimer() {
        service.setUpdates(events);
        when(db.findOne(any(Query.class),eq(Order.class))).thenReturn(order);
        when(db.findAndModify(any(Query.class),any(Update.class),any(FindAndModifyOptions.class),
                eq(Order.class))).thenReturn(order).thenReturn(null);
        service.notifyArrival("abc", 2L);
        var query = ArgumentCaptor.forClass(Query.class);
        var update = ArgumentCaptor.forClass(Update.class);
        verify(db).findAndModify(query.capture(),update.capture(),any(FindAndModifyOptions.class),eq(Order.class));
        Document conditions = query.getValue().getQueryObject();
        assertEquals(2L, conditions.get("sellerId"));
        assertTrue(conditions.containsKey("arrivalNotifiedAt"));
        assertNull(conditions.get("arrivalNotifiedAt"));
        assertEquals("paid", conditions.get("paymentStatus"));
        assertEquals("shipped", conditions.get("shipmentStatus"));
        assertFalse(conditions.get("shippingCode").toString().contains("meet"));
        Document set = (Document) update.getValue().getUpdateObject().get("$set");
        assertEquals(Duration.ofDays(7), Duration.between((Instant)set.get("arrivalNotifiedAt"),
                (Instant)set.get("autoCompleteAt")));
        assertThrows(ResponseStatusException.class, () -> service.notifyArrival("abc",2L));
        verify(events,times(1)).changed(eq(order),eq(2L),contains("7 天"));
    }

    @Test void strangerOrPendingCaseCannotStartTimer() {
        service.setUpdates(events);
        assertThrows(ResponseStatusException.class, () -> service.notifyArrival("abc",3L));
        when(db.findOne(any(Query.class),eq(Order.class))).thenReturn(order);
        when(db.exists(any(Query.class),eq(Report.class))).thenReturn(true);
        assertThrows(ResponseStatusException.class, () -> service.notifyArrival("abc",2L));
        verifyNoInteractions(events);
    }

    @Test void finalWriteRechecksDeadlineAndHoldsAndCompletesOnlyOnce() {
        service.setUpdates(events);
        when(db.findAndModify(any(Query.class),any(Update.class),any(FindAndModifyOptions.class),
                eq(Order.class))).thenReturn(order).thenReturn(null);
        assertTrue(service.completeIfDue("abc"));
        assertFalse(service.completeIfDue("abc"));
        verify(events).refresh(order);
        var query = ArgumentCaptor.forClass(Query.class);
        verify(db,times(2)).findAndModify(query.capture(),any(Update.class),any(FindAndModifyOptions.class),eq(Order.class));
        Document criteria = query.getValue().getQueryObject();
        assertEquals("processing",criteria.get("status"));
        assertTrue(criteria.containsKey("receiptPausedAt"));
        assertTrue(criteria.containsKey("receiptBlocked"));
        assertTrue(((Document)criteria.get("autoCompleteAt")).containsKey("$lte"));
        assertTrue(((Document)criteria.get("arrivalNotifiedAt")).containsKey("$lte"));
    }

    @Test void lastRejectedReportRestoresOnlyRemainingTime() {
        when(db.findById("abc",Order.class)).thenReturn(order);
        when(order.getStatus()).thenReturn("processing");
        when(order.getShippingCode()).thenReturn("post");
        Instant now = Instant.now();
        when(order.getAutoCompleteAt()).thenReturn(now.plus(Duration.ofDays(2)));
        when(order.getReceiptPausedAt()).thenReturn(now.minus(Duration.ofDays(1)));
        var report = mock(Report.class);
        when(report.orderId()).thenReturn("abc");
        when(report.status()).thenReturn("REJECTED");
        when(db.exists(any(Query.class),eq(Report.class))).thenReturn(true,false);
        ReceiptHolds.sync(db,report);
        ReceiptHolds.sync(db,report);
        var updates = ArgumentCaptor.forClass(Update.class);
        verify(db,times(2)).updateFirst(any(Query.class),updates.capture(),eq(Order.class));
        assertFalse(updates.getAllValues().get(0).getUpdateObject().containsKey("$unset"));
        var fields = (Document)updates.getValue().getUpdateObject().get("$set");
        var newTime = (Instant)fields.get("autoCompleteAt");
        assertFalse(newTime.isBefore(now.plus(Duration.ofDays(3))));
        assertFalse(newTime.isAfter(Instant.now().plus(Duration.ofDays(3))));
    }

    @Test void confirmedCaseStopsAutomaticCompletion() {
        when(db.findById("abc",Order.class)).thenReturn(order);
        when(order.getStatus()).thenReturn("processing");
        when(order.getShippingCode()).thenReturn("seven");
        var report = mock(Report.class);
        when(report.orderId()).thenReturn("abc");
        when(report.status()).thenReturn("CONFIRMED");
        ReceiptHolds.sync(db,report);
        var updates = ArgumentCaptor.forClass(Update.class);
        verify(db).updateFirst(any(Query.class),updates.capture(),eq(Order.class));
        var fields = updates.getValue().getUpdateObject();
        assertEquals(true,((Document)fields.get("$set")).get("receiptBlocked"));
        assertTrue(((Document)fields.get("$unset")).containsKey("autoCompleteAt"));
    }
}
