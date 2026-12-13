package com.amigoscode.sqsvisibility.worker;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs workers on their own threads, each calling pollOnce() in a loop, until stopped. */
public final class WorkerGroup implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(WorkerGroup.class);

    private final List<InvoiceWorker> workers;
    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean stopped;

    private WorkerGroup(List<InvoiceWorker> workers) {
        this.workers = List.copyOf(workers);
    }

    public static WorkerGroup start(List<InvoiceWorker> workers) {
        WorkerGroup group = new WorkerGroup(workers);
        for (InvoiceWorker worker : group.workers) {
            Thread thread = Thread.ofPlatform().name(worker.name()).daemon().start(() -> group.loop(worker));
            group.threads.add(thread);
        }
        return group;
    }

    private void loop(InvoiceWorker worker) {
        while (!stopped) {
            try {
                worker.pollOnce();
            } catch (Throwable e) {
                if (stopped) {
                    return; // the SqsClient was closed under a receive that was still waiting
                }
                log.warn("{} poll failed: {}", worker.name(), e.toString());
                pause();
            }
        }
    }

    public List<InvoiceWorker> workers() {
        return workers;
    }

    /**
     * Asks every worker to stop after its current poll, and waits up to 2 seconds for them. A worker
     * still inside a long poll is not waited for: it ends when the SqsClient is closed.
     */
    @Override
    public void close() {
        stopped = true;
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        for (Thread thread : threads) {
            long left = Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
            try {
                thread.join(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static void pause() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
