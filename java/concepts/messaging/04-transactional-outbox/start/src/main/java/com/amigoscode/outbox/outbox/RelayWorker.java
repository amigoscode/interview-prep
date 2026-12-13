package com.amigoscode.outbox.outbox;

import com.amigoscode.outbox.fault.SimulatedCrash;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Runs the relays in the background: {@code outbox.relay.instances} of them, each on its own thread
 * with its own database connection and its own transactions, exactly as if each ran in its own
 * instance of the order service. Each one polls the outbox, and waits {@code outbox.relay.poll-ms}
 * when there is nothing to publish or a poll failed. The first one also deletes old sent rows.
 */
@Component
public class RelayWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RelayWorker.class);

    /** What one relay has done since the worker started. */
    public record Stats(int published, int failures, int crashes) {
    }

    private final OutboxRelays relays;
    private final OutboxCleanup cleanup;
    private final int instances;
    private final long pollMillis;
    private final boolean autoStartup;
    private final Duration retention;
    private final Duration cleanupInterval;

    private final Map<String, AtomicInteger[]> stats = new ConcurrentHashMap<>();
    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean running;

    public RelayWorker(OutboxRelays relays, OutboxCleanup cleanup,
                       @Value("${outbox.relay.instances}") int instances,
                       @Value("${outbox.relay.poll-ms}") long pollMillis,
                       @Value("${outbox.relay.auto-startup:true}") boolean autoStartup,
                       @Value("${outbox.cleanup.retention}") Duration retention,
                       @Value("${outbox.cleanup.interval}") Duration cleanupInterval) {
        this.relays = relays;
        this.cleanup = cleanup;
        this.instances = instances;
        this.pollMillis = pollMillis;
        this.autoStartup = autoStartup;
        this.retention = retention;
        this.cleanupInterval = cleanupInterval;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        stats.clear();
        for (int i = 1; i <= instances; i++) {
            OutboxRelay relay = relays.create("relay-" + i);
            boolean cleans = i == 1;
            stats.put(relay.name(), new AtomicInteger[] {new AtomicInteger(), new AtomicInteger(), new AtomicInteger()});
            threads.add(Thread.ofPlatform().name(relay.name()).daemon().start(() -> run(relay, cleans)));
        }
    }

    private void run(OutboxRelay relay, boolean cleans) {
        AtomicInteger[] counters = stats.get(relay.name());
        long nextCleanup = System.nanoTime() + cleanupInterval.toNanos();
        while (running) {
            try {
                int published = relay.publishBatch();
                counters[0].addAndGet(published);
                if (cleans && System.nanoTime() > nextCleanup) {
                    nextCleanup = System.nanoTime() + cleanupInterval.toNanos();
                    cleanup.deleteSentOlderThan(retention);
                }
                if (published == 0) {
                    sleep();
                }
            } catch (SimulatedCrash e) {
                // The relay "died" and comes back: whatever it had not marked as sent is still unsent.
                counters[2].incrementAndGet();
                log.warn("{}: {}. Restarting.", relay.name(), e.getMessage());
                sleep();
            } catch (RuntimeException e) {
                counters[1].incrementAndGet();
                log.warn("{}: {}", relay.name(), e.getMessage());
                sleep();
            }
        }
    }

    private void sleep() {
        try {
            Thread.sleep(pollMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }

    @Override
    public synchronized void stop() {
        running = false;
        for (Thread thread : threads) {
            try {
                thread.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        threads.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public boolean isAutoStartup() {
        return autoStartup;
    }

    /** Published, failed and crashed polls per relay, since the worker started. */
    public Map<String, Stats> stats() {
        Map<String, Stats> result = new TreeMap<>();
        stats.forEach((name, c) -> result.put(name, new Stats(c[0].get(), c[1].get(), c[2].get())));
        return result;
    }
}
