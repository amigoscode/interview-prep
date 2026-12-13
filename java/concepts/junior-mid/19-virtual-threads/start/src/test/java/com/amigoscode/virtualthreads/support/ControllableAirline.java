package com.amigoscode.virtualthreads.support;

import com.amigoscode.virtualthreads.airline.AirlineBusyException;
import com.amigoscode.virtualthreads.airline.AirlineClient;
import com.amigoscode.virtualthreads.airline.AirlineQuote;
import com.amigoscode.virtualthreads.airline.AirlineUnavailableException;
import com.amigoscode.virtualthreads.threads.InFlightRequests;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Replaces the airline in the integration tests. Instead of sleeping, every call can be held at a
 * gate until the test releases it, so a test decides exactly when the "slow" call ends, and can
 * count how many callers are inside at the same moment. It can also behave like the real airline's
 * rate limit, and fail on purpose.
 */
public class ControllableAirline implements AirlineClient {

    public static final long PRICE_CENTS = 41_250;

    private final InFlightRequests inFlight;

    private final AtomicInteger arrivals = new AtomicInteger();
    private final AtomicInteger inProgress = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();
    private final AtomicInteger fromVirtualThreads = new AtomicInteger();
    private final AtomicInteger fromOtherThreads = new AtomicInteger();
    private final AtomicInteger failuresLeft = new AtomicInteger();
    private volatile int refuseAbove;
    private volatile CountDownLatch gate;

    public ControllableAirline(InFlightRequests inFlight) {
        this.inFlight = inFlight;
    }

    public void reset() {
        release();
        arrivals.set(0);
        peak.set(0);
        fromVirtualThreads.set(0);
        fromOtherThreads.set(0);
        failuresLeft.set(0);
        refuseAbove = 0;
        gate = null;
    }

    /** Every call waits at the gate until {@link #release()}. */
    public void holdEveryCall() {
        gate = new CountDownLatch(1);
    }

    public void release() {
        CountDownLatch current = gate;
        if (current != null) {
            current.countDown();
        }
    }

    /** Like the real airline: a call that finds more than {@code limit} calls in progress is refused (429). */
    public void refuseAbove(int limit) {
        refuseAbove = limit;
    }

    /** The next {@code calls} calls fail straight away, as if the airline were down. */
    public void failNext(int calls) {
        failuresLeft.set(calls);
    }

    /** Calls that reached the airline since the last reset. */
    public int arrivals() {
        return arrivals.get();
    }

    /** The most calls that were in progress at the same moment. */
    public int peak() {
        return peak.get();
    }

    public int fromVirtualThreads() {
        return fromVirtualThreads.get();
    }

    /** Calls made by a thread that is not the thread serving the request. */
    public int fromOtherThreads() {
        return fromOtherThreads.get();
    }

    @Override
    public AirlineQuote quote(String route) {
        if (failuresLeft.getAndDecrement() > 0) {
            throw new AirlineUnavailableException("The airline is down (a failure the test asked for)");
        }
        Thread caller = Thread.currentThread();
        if (caller.isVirtual()) {
            fromVirtualThreads.incrementAndGet();
        }
        if (!inFlight.liveThreads().contains(caller)) {
            fromOtherThreads.incrementAndGet();
        }
        arrivals.incrementAndGet();
        int now = inProgress.incrementAndGet();
        peak.accumulateAndGet(now, Math::max);
        try {
            boolean tooMany = refuseAbove > 0 && now > refuseAbove;
            CountDownLatch current = gate;
            if (current != null && !current.await(30, TimeUnit.SECONDS)) {
                throw new AirlineUnavailableException("The test never released the airline gate");
            }
            if (tooMany) {
                throw new AirlineBusyException("The airline answered 429 Too Many Requests: " + now
                        + " calls were in progress, it allows " + refuseAbove);
            }
            return new AirlineQuote("Skyway", PRICE_CENTS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AirlineUnavailableException("Interrupted", e);
        } finally {
            inProgress.decrementAndGet();
        }
    }
}
