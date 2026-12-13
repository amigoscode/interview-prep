package com.amigoscode.caching.support;

import com.amigoscode.caching.product.PriceHistory;
import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Replaces the price history in integration tests. It is called inside the transaction that changes
 * the price, which makes it the place to stop that transaction just before it commits: the new price
 * is written but nobody else can see it yet.
 */
public class ControllablePriceHistory implements PriceHistory {

    private volatile CountDownLatch commitGate;
    private volatile CountDownLatch aboutToCommit;

    public void reset() {
        releaseTheCommit();
        commitGate = null;
        aboutToCommit = null;
    }

    /** The next price change stops right before its commit, until {@link #releaseTheCommit()}. */
    public void holdTheNextCommit() {
        aboutToCommit = new CountDownLatch(1);
        commitGate = new CountDownLatch(1);
    }

    /** Waits until the held price change has reached its commit. */
    public void awaitTheCommit() throws InterruptedException {
        if (!aboutToCommit.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("The price change never reached its commit");
        }
    }

    public void releaseTheCommit() {
        CountDownLatch gate = commitGate;
        if (gate != null) {
            gate.countDown();
        }
    }

    @Override
    public void record(long productId, BigDecimal oldPrice, BigDecimal newPrice) {
        CountDownLatch gate = commitGate;
        CountDownLatch reached = aboutToCommit;
        if (gate == null || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                reached.countDown();
                try {
                    gate.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
    }
}
