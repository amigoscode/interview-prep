package com.amigoscode.migrations.support;

import com.amigoscode.migrations.backfill.Backfill;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A gate for the backfill: when batch {@code batch} has run its UPDATE, and before it commits, the
 * backfill stops here until the test calls {@link #release()}. No sleeps: the test waits for
 * {@link #reached()} and the backfill waits for the test.
 */
public final class PauseAt implements Backfill.Listener {

    private final int batch;
    private final CountDownLatch reached = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);
    private volatile int batchesSeen;

    public PauseAt(int batch) {
        this.batch = batch;
    }

    @Override
    public void batchUpdated(int batchNumber, int rows) throws InterruptedException {
        batchesSeen = batchNumber;
        if (batchNumber == batch) {
            reached.countDown();
            if (!released.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the test never released the backfill");
            }
        }
    }

    public boolean reached() {
        return reached.getCount() == 0;
    }

    public int batchesSeen() {
        return batchesSeen;
    }

    public void release() {
        released.countDown();
    }
}
