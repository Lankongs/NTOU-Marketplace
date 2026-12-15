package com.NTOUMarketplace.backend.order;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OrderSubmissionAutoRecoveryTest {

    private static final String KEY = "550e8400-e29b-41d4-a716-446655440000";

    @Test
    void schedulerDoesNothingWhenDisabled() {
        MongoOperations operations = mock(MongoOperations.class);
        var service = new OrderSubmissionService(mock(OrderSubmissionRepository.class), operations);
        service.cancelExpiredPendingSubmissions();
        verifyNoInteractions(operations);
    }

    @Test
    void schedulerAttemptsAtomicTransitionOnlyWhenEnabled() {
        MongoOperations operations = mock(MongoOperations.class);
        var service = new OrderSubmissionService(mock(OrderSubmissionRepository.class), operations);
        ReflectionTestUtils.setField(service, "automaticAbandonmentEnabled", true);
        ReflectionTestUtils.setField(service, "abandonmentTimeoutSeconds", 60L);
        when(operations.find(any(Query.class), eq(OrderSubmission.class)))
                .thenReturn(List.of(OrderSubmission.createPending(100L, KEY)));
        service.cancelExpiredPendingSubmissions();
        var captor = org.mockito.ArgumentCaptor.forClass(Query.class);
        verify(operations).findAndModify(captor.capture(), any(), any(), eq(OrderSubmission.class));
        org.junit.jupiter.api.Assertions.assertEquals("pending",
                captor.getValue().getQueryObject().getString("status"));
    }
}
