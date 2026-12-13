package com.amigoscode.scheduling.deploy;

import com.amigoscode.scheduling.job.JobListener;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Holds job runs inside the job, right after they loaded their invoices, until {@link #open()}. One Gate
 * is shared by all instances. No sleeps: the caller waits for {@link #entered(String)} and the job waits
 * for the caller, so "instance-1 is still sending while instance-2's tick fires" happens on every run.
 */
public final class Gate implements JobListener {

    /** One line per thing that happened inside a job, in order, for ./demo to print. */
    public record Event(String instance, String what) {
    }

    private volatile CountDownLatch open = new CountDownLatch(0);
    private final Map<String, CompletableFuture<Integer>> entered = new ConcurrentHashMap<>();
    private final Map<String, Boolean> released = new ConcurrentHashMap<>();
    private final List<Event> events = new CopyOnWriteArrayList<>();

    /** From now on a job that gets in stops after loading its invoices. */
    public void close() {
        open = new CountDownLatch(1);
    }

    /** Lets every held job carry on, and every later one go straight through. */
    public void open() {
        open.countDown();
    }

    /** Forgets who got in. Call it between ticks that should be counted separately. */
    public void clear() {
        entered.clear();
        released.clear();
        events.clear();
    }

    /** Completes, with the number of invoices loaded, once that instance's job has got past its lock. */
    public CompletableFuture<Integer> entered(String instance) {
        return entered.computeIfAbsent(instance, name -> new CompletableFuture<>());
    }

    public boolean hasEntered(String instance) {
        return entered(instance).isDone();
    }

    /** What pg_advisory_unlock returned, or null if the job never asked. */
    public Boolean lockReleased(String instance) {
        return released.get(instance);
    }

    public List<Event> events() {
        return List.copyOf(events);
    }

    @Override
    public void loaded(String instance, int invoices) {
        events.add(new Event(instance, "got in, loaded " + invoices + " invoices to remind"));
        entered(instance).complete(invoices);
        try {
            if (!open.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("nobody opened the gate for " + instance);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void finished(String instance, int invoices, int sent) {
        events.add(new Event(instance, "finished, sent " + sent + " of " + invoices));
    }

    @Override
    public void lockReleased(String instance, boolean released) {
        this.released.put(instance, released);
        events.add(new Event(instance, "released the advisory lock: " + released));
    }
}
