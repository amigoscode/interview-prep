package com.amigoscode.sqsdlq.support;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.account.FraudCheck;
import com.amigoscode.sqsdlq.account.FraudCheckUnavailableException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Replaces the real fraud check in the tests. The fraud check runs in the middle of handling an
 * event, so controlling it lets a test fail an event as often as it likes, or hold it in a worker's
 * hands until the test says so, instead of hoping that the timing works out.
 */
public class ControllableFraudCheck implements FraudCheck {

    private final Map<String, Integer> failFirst = new ConcurrentHashMap<>();
    private volatile Set<String> failAlways = Set.of();
    private volatile String held;
    private volatile CountDownLatch gate;

    public void reset() {
        release();
        failFirst.clear();
        failAlways = Set.of();
        held = null;
        gate = null;
    }

    /** This event fails on its first {@code times} receives, and passes after that. */
    public void failFirstAttempts(String eventId, int times) {
        failFirst.put(eventId, times);
    }

    /** These events fail on every receive. */
    public void failAlways(String... eventIds) {
        failAlways = Set.of(eventIds);
    }

    /** The worker that gets this event stops in the fraud check until {@link #release()}. */
    public void holdUntilReleased(String eventId) {
        gate = new CountDownLatch(1);
        held = eventId;
    }

    public void release() {
        CountDownLatch current = gate;
        if (current != null) {
            current.countDown();
        }
    }

    @Override
    public void check(AccountEvent event, int receiveCount) {
        CountDownLatch currentGate = gate;
        if (currentGate != null && event.eventId().equals(held)) {
            try {
                currentGate.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FraudCheckUnavailableException("interrupted");
            }
        }
        if (failAlways.contains(event.eventId()) || receiveCount <= failFirst.getOrDefault(event.eventId(), 0)) {
            throw new FraudCheckUnavailableException("fraud check failed for " + event.eventId());
        }
    }
}
