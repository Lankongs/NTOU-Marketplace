package com.NTOUMarketplace.backend.product;

import com.NTOUMarketplace.backend.moderation.TradingGuard;
import com.NTOUMarketplace.backend.moderation.TradingStatus;
import com.mongodb.MongoException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BidConcurrencyTest {
    @Test void differentBuyersDoNotWriteTheSharedSellerGuard() {
        MongoTemplate db = mock(MongoTemplate.class);
        TradingGuard.requireBidAllowed(db, 1L, 9L);
        TradingGuard.requireBidAllowed(db, 2L, 9L);
        verify(db, times(2)).upsert(any(Query.class), any(Update.class), eq("trading_guards"));
        for (long buyer : new long[]{1, 2}) {
            verify(db).upsert(argThat((Query q) -> Long.valueOf(buyer).equals(q.getQueryObject().get("_id"))),
                    any(Update.class), eq("trading_guards"));
        }
        verify(db, times(2)).exists(argThat((Query q) -> Long.valueOf(9).equals(q.getQueryObject().get("_id"))),
                eq(TradingStatus.class));
    }

    @Test void eitherSuspendedPartyBlocksBid() {
        for (long suspended : new long[]{1, 9}) {
            MongoTemplate db = mock(MongoTemplate.class);
            when(db.exists(any(Query.class), eq(TradingStatus.class))).thenAnswer(invocation ->
                    Long.valueOf(suspended).equals(invocation.getArgument(0, Query.class).getQueryObject().get("_id")));
            var error = assertThrows(ResponseStatusException.class, () -> TradingGuard.requireBidAllowed(db, 1L, 9L));
            assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
        }
    }

    @Test void transientFailureStartsAnotherAttempt() {
        AtomicInteger calls = new AtomicInteger();
        String result = BidRetry.execute(() -> BidRetry.beforeCommit(() -> {
            if (calls.incrementAndGet() == 1) {
                MongoException error = new MongoException("temporary");
                error.addLabel("TransientTransactionError");
                throw new IllegalStateException(error);
            }
            return "ok";
        }));
        assertEquals("ok", result);
        assertEquals(2, calls.get());
    }

    @Test void conflictLimitIsThreeAttempts() {
        AtomicInteger calls = new AtomicInteger();
        var error = assertThrows(ResponseStatusException.class, () -> BidRetry.execute(() ->
                BidRetry.beforeCommit(() -> {
                    calls.incrementAndGet();
                    throw new MongoException(112, "write conflict");
                })));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(3, calls.get());
    }

    @Test void businessRejectionOrUncertainCommitIsNeverReplayed() {
        MongoException uncertain = new MongoException(112, "uncertain");
        uncertain.addLabel("UnknownTransactionCommitResult");
        for (RuntimeException failure : new RuntimeException[]{
                new ResponseStatusException(HttpStatus.BAD_REQUEST), uncertain, new MongoException(13, "denied")}) {
            AtomicInteger calls = new AtomicInteger();
            assertSame(failure, assertThrows(RuntimeException.class, () -> BidRetry.execute(() ->
                    BidRetry.beforeCommit(() -> {
                        calls.incrementAndGet();
                        throw failure;
                    }))));
            assertEquals(1, calls.get());
        }
    }

    @Test void noReplayOutsideTransactionBody() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(MongoException.class, () -> BidRetry.execute(() -> {
            calls.incrementAndGet();
            BidRetry.beforeCommit(() -> "done");
            throw new MongoException(112, "after commit");
        }));
        assertEquals(1, calls.get());
    }

    @Test void noRetryInsideExistingTransaction() {
        AtomicInteger calls = new AtomicInteger();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(ResponseStatusException.class, () -> BidRetry.execute(() ->
                    BidRetry.beforeCommit(() -> {
                        calls.incrementAndGet();
                        throw new MongoException(112, "write conflict");
                    })));
            assertEquals(1, calls.get());
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
