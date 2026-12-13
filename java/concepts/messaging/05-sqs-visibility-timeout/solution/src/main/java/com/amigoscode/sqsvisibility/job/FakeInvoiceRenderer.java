package com.amigoscode.sqsvisibility.job;

import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Pretends to render a PDF by sleeping for jobs.render-millis. ./demo tells it which jobs crash
 * or are slow on their first attempt. The tests replace it with a renderer they control exactly.
 */
@Component
public class FakeInvoiceRenderer implements InvoiceRenderer {

    private final long renderMillis;
    private volatile Set<String> crashOnFirstAttempt = Set.of();
    private volatile Set<String> slowOnFirstAttempt = Set.of();
    private volatile long slowMillis;

    public FakeInvoiceRenderer(@Value("${jobs.render-millis}") long renderMillis) {
        this.renderMillis = renderMillis;
    }

    /** These jobs crash the first time they run, and work on any later attempt. */
    public void crashOnFirstAttempt(Set<String> jobIds) {
        this.crashOnFirstAttempt = Set.copyOf(jobIds);
    }

    /** These jobs take {@code millis} the first time they run, and the normal time after that. */
    public void slowOnFirstAttempt(Set<String> jobIds, long millis) {
        this.slowOnFirstAttempt = Set.copyOf(jobIds);
        this.slowMillis = millis;
    }

    @Override
    public void render(JobDelivery delivery) {
        boolean firstAttempt = delivery.receiveCount() == 1;
        sleep(firstAttempt && slowOnFirstAttempt.contains(delivery.jobId()) ? slowMillis : renderMillis);
        if (firstAttempt && crashOnFirstAttempt.contains(delivery.jobId())) {
            throw new WorkerCrashedException(delivery.worker() + " crashed while rendering " + delivery.jobId());
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WorkerCrashedException("interrupted");
        }
    }
}
