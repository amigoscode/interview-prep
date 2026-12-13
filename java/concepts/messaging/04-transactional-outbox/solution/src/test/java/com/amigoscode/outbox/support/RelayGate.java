package com.amigoscode.outbox.support;

import com.amigoscode.outbox.outbox.OutboxMessage;
import com.amigoscode.outbox.outbox.RelayHooks;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stops a relay right after it has read its first batch, before it publishes anything, until the
 * test releases it. That is how a test lines up two relays the way a race lines them up, instead
 * of hoping it happens. If nobody releases it, it goes on after 30 seconds.
 */
public class RelayGate implements RelayHooks {

    private final CountDownLatch claimed = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicBoolean first = new AtomicBoolean(true);
    private final List<OutboxMessage> batch = new CopyOnWriteArrayList<>();

    @Override
    public void claimed(String relay, List<OutboxMessage> rows) {
        if (!first.compareAndSet(true, false)) {
            return;
        }
        batch.addAll(rows);
        claimed.countDown();
        try {
            release.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits until the relay has read its first batch and stopped. */
    public void awaitClaimed() throws InterruptedException {
        if (!claimed.await(30, TimeUnit.SECONDS)) {
            throw new IllegalStateException("The relay did not read a batch within 30 seconds");
        }
    }

    public void release() {
        release.countDown();
    }

    /** The rows of the first batch the relay read. */
    public List<OutboxMessage> batch() {
        return List.copyOf(batch);
    }
}
