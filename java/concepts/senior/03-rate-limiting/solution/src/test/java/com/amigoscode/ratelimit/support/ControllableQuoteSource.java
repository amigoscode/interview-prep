package com.amigoscode.ratelimit.support;

import com.amigoscode.ratelimit.quote.Quote;
import com.amigoscode.ratelimit.quote.QuoteSource;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Replaces the price feed in the tests. It answers at once, writes down which client it served in
 * which order, and can hold every request until the test lets go.
 */
public class ControllableQuoteSource implements QuoteSource {

    private final List<String> served = new CopyOnWriteArrayList<>();
    private volatile CountDownLatch gate;

    public void reset() {
        release();
        gate = null;
        served.clear();
    }

    public void holdUntilReleased() {
        gate = new CountDownLatch(1);
    }

    public void release() {
        CountDownLatch current = gate;
        if (current != null) {
            current.countDown();
        }
    }

    /** The clients in the order the quote engine started serving them. */
    public List<String> servedInOrder() {
        return List.copyOf(served);
    }

    @Override
    public Quote load(String symbol, String client) {
        served.add(client);
        CountDownLatch current = gate;
        if (current != null) {
            try {
                current.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return new Quote(symbol, new BigDecimal("101.25"));
    }
}
