package com.NTOUMarketplace.backend.product;

import com.mongodb.MongoException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/** 只重試交易本體內的暫時衝突。提交、回滾及提交後事件的例外均不重送。 */
final class BidRetry {
    private BidRetry() {}

    private static final class Conflict extends RuntimeException {
        Conflict(RuntimeException cause) { super(cause); }
    }

    static <T> T beforeCommit(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException failure) {
            if (failure instanceof ResponseStatusException || !transientConflict(failure)) throw failure;
            throw new Conflict(failure);
        }
    }

    private static boolean transientConflict(Throwable failure) {
        boolean retry = false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof MongoException mongo) {
                if (mongo.hasErrorLabel("UnknownTransactionCommitResult")) return false;
                retry |= mongo.getCode() == 112 || mongo.hasErrorLabel("TransientTransactionError");
            }
        }
        return retry;
    }

    static <T> T execute(Supplier<T> transaction) {
        boolean nested = TransactionSynchronizationManager.isActualTransactionActive();
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.get();
            } catch (Conflict conflict) {
                if (nested || attempt >= 3) throw busy(conflict);
                try {
                    long delay = 10L * attempt;
                    Thread.sleep(ThreadLocalRandom.current().nextLong(delay, delay * 2));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw busy(conflict);
                }
            }
        }
    }

    private static ResponseStatusException busy(Conflict conflict) {
        return new ResponseStatusException(HttpStatus.CONFLICT, "競標資料正在更新，請確認最新價格後再出價。", conflict);
    }
}
