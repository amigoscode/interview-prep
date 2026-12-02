package com.amigoscode.virtualthreads.threads;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Counts the requests that are being served right now, and remembers which threads served them.
 * The controllers call {@link #enter()} first thing and close the ticket last thing, so "in flight"
 * means: a thread has picked the request up and is working on it, or waiting inside it. Used by
 * the demo, inspect and the tests. Nothing to change here.
 */
@Component
public class InFlightRequests {

    private final AtomicInteger current = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();
    private final AtomicInteger served = new AtomicInteger();
    private final AtomicInteger virtual = new AtomicInteger();
    private final AtomicInteger platform = new AtomicInteger();
    private final Set<String> threadNames = ConcurrentHashMap.newKeySet();
    private final Set<String> carriers = ConcurrentHashMap.newKeySet();
    private final Set<Thread> live = ConcurrentHashMap.newKeySet();

    /** One request. Close it when the request is finished (try-with-resources). */
    public interface Ticket extends AutoCloseable {
        @Override
        void close();
    }

    public Ticket enter() {
        Thread thread = Thread.currentThread();
        int now = current.incrementAndGet();
        peak.accumulateAndGet(now, Math::max);
        served.incrementAndGet();
        (thread.isVirtual() ? virtual : platform).incrementAndGet();
        threadNames.add(thread.getName());
        String carrier = carrierOf(thread);
        if (carrier != null) {
            carriers.add(carrier);
        }
        live.add(thread);
        return () -> {
            live.remove(thread);
            current.decrementAndGet();
        };
    }

    /**
     * The carrier a virtual thread is mounted on right now, read from its toString():
     * {@code VirtualThread[#52,tomcat-handler-0]/runnable@ForkJoinPool-1-worker-3}. Null for a
     * platform thread, and for a virtual thread that is unmounted (parked) at this moment.
     */
    public static String carrierOf(Thread thread) {
        String text = thread.toString();
        int at = text.lastIndexOf('@');
        return thread.isVirtual() && at > 0 ? text.substring(at + 1) : null;
    }

    /** Requests being served right now. */
    public int current() {
        return current.get();
    }

    /** The most requests that were in flight at the same moment since the last reset. */
    public int peak() {
        return peak.get();
    }

    public int served() {
        return served.get();
    }

    public int servedByVirtualThreads() {
        return virtual.get();
    }

    public int servedByPlatformThreads() {
        return platform.get();
    }

    /** The names of the threads that served requests since the last reset. */
    public Set<String> threadNames() {
        return Set.copyOf(threadNames);
    }

    /** The carrier threads the virtual request threads were mounted on when they started. */
    public Set<String> carriers() {
        return Set.copyOf(carriers);
    }

    /** The threads serving a request right now. */
    public List<Thread> liveThreads() {
        return List.copyOf(live);
    }

    public void reset() {
        peak.set(current.get());
        served.set(0);
        virtual.set(0);
        platform.set(0);
        threadNames.clear();
        carriers.clear();
    }
}
