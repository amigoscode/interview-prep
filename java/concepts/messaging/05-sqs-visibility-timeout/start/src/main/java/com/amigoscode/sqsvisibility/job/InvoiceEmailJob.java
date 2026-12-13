package com.amigoscode.sqsvisibility.job;

import org.springframework.stereotype.Component;

/**
 * The job itself: render the invoice PDF, then e-mail it to the customer. The fake mail server
 * is the job_run table: a run that ends SENT is an e-mail a customer received.
 */
@Component
public class InvoiceEmailJob {

    private final InvoiceRenderer renderer;
    private final JobRuns runs;

    public InvoiceEmailJob(InvoiceRenderer renderer, JobRuns runs) {
        this.renderer = renderer;
        this.runs = runs;
    }

    /** Runs the job once. Throws {@link WorkerCrashedException} when the worker crashes half way. */
    public Outcome run(JobDelivery delivery) {
        long runId = runs.started(delivery);
        try {
            renderer.render(delivery);
            runs.finished(runId, Outcome.SENT);
            return Outcome.SENT;
        } catch (RuntimeException e) {
            runs.finished(runId, Outcome.CRASHED);
            throw e;
        }
    }
}
