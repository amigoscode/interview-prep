package com.amigoscode.sqsvisibility.job;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The job itself: render the invoice PDF, then e-mail it to the customer. The fake mail server
 * is the job_run table: a run that ends SENT is an e-mail a customer received.
 */
@Component
public class InvoiceEmailJob {

    private final InvoiceRenderer renderer;
    private final JobRuns runs;
    private final ProcessedJobs processedJobs;

    public InvoiceEmailJob(InvoiceRenderer renderer, JobRuns runs, ProcessedJobs processedJobs) {
        this.renderer = renderer;
        this.runs = runs;
        this.processedJobs = processedJobs;
    }

    /**
     * Runs the job once. Throws {@link WorkerCrashedException} when the worker crashes half way.
     *
     * <p>Idempotent: SQS delivers every message at least once, so the same job can arrive twice.
     * The claim and the e-mail share one transaction. A crash rolls the claim back, so the retry
     * can do the job; a second delivery after success finds the claim and sends nothing.
     */
    @Transactional
    public Outcome run(JobDelivery delivery) {
        long runId = runs.started(delivery);
        try {
            if (!processedJobs.claim(delivery.jobId(), delivery.worker())) {
                runs.finished(runId, Outcome.SKIPPED_DUPLICATE);
                return Outcome.SKIPPED_DUPLICATE;
            }
            renderer.render(delivery);
            runs.finished(runId, Outcome.SENT);
            return Outcome.SENT;
        } catch (RuntimeException e) {
            runs.finished(runId, Outcome.CRASHED);
            throw e;
        }
    }
}
