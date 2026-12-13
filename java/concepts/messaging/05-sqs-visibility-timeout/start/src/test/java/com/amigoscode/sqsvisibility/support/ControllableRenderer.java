package com.amigoscode.sqsvisibility.support;

import com.amigoscode.sqsvisibility.job.InvoiceRenderer;
import com.amigoscode.sqsvisibility.job.JobDelivery;
import com.amigoscode.sqsvisibility.job.WorkerCrashedException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Replaces the real renderer in the tests. Rendering is the middle of a job, so controlling it
 * lets a test crash a job, hold it for as long as it likes, or make two workers meet there,
 * instead of hoping that the timing works out.
 */
public class ControllableRenderer implements InvoiceRenderer {

    private static final long MEETING_TIMEOUT_MILLIS = 1500;

    private final Map<String, AtomicInteger> arrivals = new ConcurrentHashMap<>();
    private volatile Set<String> crashOnFirstAttempt = Set.of();
    private volatile Set<String> crashAlways = Set.of();
    private volatile CountDownLatch gate;
    private volatile CountDownLatch meeting;
    private volatile long delayMillis;

    public void reset() {
        release();
        arrivals.clear();
        crashOnFirstAttempt = Set.of();
        crashAlways = Set.of();
        gate = null;
        meeting = null;
        delayMillis = 0;
    }

    /** These jobs crash the first time they run (receive count 1), and work after that. */
    public void crashOnFirstAttempt(String... jobIds) {
        crashOnFirstAttempt = Set.of(jobIds);
    }

    /** These jobs crash every time they run. */
    public void crashAlways(String... jobIds) {
        crashAlways = Set.of(jobIds);
    }

    /** Every job stops here until {@link #release()}. */
    public void holdUntilReleased() {
        gate = new CountDownLatch(1);
    }

    public void release() {
        CountDownLatch current = gate;
        if (current != null) {
            current.countDown();
        }
    }

    /**
     * The first {@code workers} jobs wait here until all of them have arrived, so they are all in
     * the middle of a job at the same time. If the others never arrive (for example because they are
     * waiting for a database lock) the wait ends after 1.5 seconds.
     */
    public void everyoneMeets(int workers) {
        meeting = new CountDownLatch(workers);
    }

    /** Every job takes this long. */
    public void takes(long millis) {
        delayMillis = millis;
    }

    /** How many times any worker has started rendering this job. */
    public int arrivals(String jobId) {
        AtomicInteger count = arrivals.get(jobId);
        return count == null ? 0 : count.get();
    }

    public int arrivals() {
        return arrivals.values().stream().mapToInt(AtomicInteger::get).sum();
    }

    @Override
    public void render(JobDelivery delivery) {
        arrivals.computeIfAbsent(delivery.jobId(), ignored -> new AtomicInteger()).incrementAndGet();
        try {
            CountDownLatch currentMeeting = meeting;
            if (currentMeeting != null && currentMeeting.getCount() > 0) {
                currentMeeting.countDown();
                currentMeeting.await(MEETING_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            }
            CountDownLatch currentGate = gate;
            if (currentGate != null) {
                currentGate.await(30, TimeUnit.SECONDS);
            }
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WorkerCrashedException("interrupted");
        }
        boolean firstAttempt = delivery.receiveCount() == 1;
        if (crashAlways.contains(delivery.jobId()) || (firstAttempt && crashOnFirstAttempt.contains(delivery.jobId()))) {
            throw new WorkerCrashedException(delivery.worker() + " crashed while rendering " + delivery.jobId());
        }
    }
}
