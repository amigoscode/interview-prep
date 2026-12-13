package com.amigoscode.outbox.fault;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * A kill switch at the two moments where a crash hurts most. Disarmed, it does nothing. The demo
 * and the tests arm it to crash the next N times the code passes that point.
 */
@Component
public class CrashSwitch {

    public enum Point {
        /** In the order service: the transaction has committed, the event has not been sent yet. */
        AFTER_COMMIT_BEFORE_SEND("after the commit, before the send"),
        /** In the relay: Kafka has the records, the outbox rows are not marked as sent yet. */
        AFTER_PUBLISH_BEFORE_MARK("after publishing, before marking the rows as sent");

        private final String description;

        Point(String description) {
            this.description = description;
        }

        public String description() {
            return description;
        }
    }

    private final Map<Point, AtomicInteger> armed = new ConcurrentHashMap<>();
    private final Map<Point, AtomicInteger> crashes = new ConcurrentHashMap<>();

    /** The next {@code times} passes through {@code point} crash. */
    public void arm(Point point, int times) {
        armed.put(point, new AtomicInteger(times));
    }

    public void reset() {
        armed.clear();
        crashes.clear();
    }

    /** Throws SimulatedCrash if this point is armed. */
    public void check(Point point) {
        AtomicInteger left = armed.get(point);
        if (left != null && left.getAndDecrement() > 0) {
            crashes.computeIfAbsent(point, p -> new AtomicInteger()).incrementAndGet();
            throw new SimulatedCrash(point.description());
        }
    }

    /** How many times this point has crashed since the last reset. */
    public int crashes(Point point) {
        AtomicInteger count = crashes.get(point);
        return count == null ? 0 : count.get();
    }
}
