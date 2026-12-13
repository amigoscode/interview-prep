package com.amigoscode.caching.support;

import com.amigoscode.caching.product.ProductNotFoundException;
import com.amigoscode.caching.product.ProductSource;
import com.amigoscode.caching.product.ProductView;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Replaces the slow source in integration tests. It reads the same row from Postgres, counts every
 * call per product, and can hold callers back, so a test can force "everybody misses the cache at
 * the same moment" on purpose instead of hoping that threads happen to overlap.
 */
public class ControllableProductSource implements ProductSource {

    private static final long MEETING_TIMEOUT_MILLIS = 1500;

    private final JdbcTemplate jdbc;
    private final Map<Long, AtomicInteger> calls = new ConcurrentHashMap<>();
    private final AtomicInteger arrivals = new AtomicInteger();
    private volatile int meetingSize;
    private volatile CountDownLatch meeting;
    private volatile CountDownLatch gate;

    public ControllableProductSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void reset() {
        release();
        calls.clear();
        arrivals.set(0);
        meetingSize = 0;
        meeting = null;
        gate = null;
    }

    /**
     * The first {@code callers} wait here until all of them have arrived, so all of them have missed
     * the cache before any of them can fill it. If the others never arrive (because something made
     * them wait for the first one) the wait ends after 1.5 seconds.
     */
    public void everyoneMissesBeforeAnyoneLoads(int callers) {
        meetingSize = callers;
        meeting = new CountDownLatch(callers);
    }

    /** Every caller stops here until {@link #release()}. */
    public void holdUntilReleased() {
        gate = new CountDownLatch(1);
    }

    public void release() {
        CountDownLatch current = gate;
        if (current != null) {
            current.countDown();
        }
    }

    /** How many calls have started, for any product. */
    public int arrivals() {
        return arrivals.get();
    }

    /** How many times product {@code productId} was loaded. */
    public int calls(long productId) {
        AtomicInteger count = calls.get(productId);
        return count == null ? 0 : count.get();
    }

    @Override
    public ProductView load(long productId) {
        calls.computeIfAbsent(productId, id -> new AtomicInteger()).incrementAndGet();
        int arrival = arrivals.incrementAndGet();
        try {
            CountDownLatch currentMeeting = meeting;
            if (currentMeeting != null && arrival <= meetingSize) {
                currentMeeting.countDown();
                currentMeeting.await(MEETING_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            }
            CountDownLatch currentGate = gate;
            if (currentGate != null) {
                currentGate.await(20, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        List<ProductView> found = jdbc.query("select id, name, price from product where id = ?",
                (row, i) -> new ProductView(row.getLong("id"), row.getString("name"), row.getObject("price", BigDecimal.class)),
                productId);
        if (found.isEmpty()) {
            throw new ProductNotFoundException(productId);
        }
        return found.getFirst();
    }
}
