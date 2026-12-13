package com.amigoscode.sqsvisibility.job;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes the job_run table: one row per run of a job. A run that ends SENT is an e-mail the
 * customer received. Every write commits at once in its own transaction, so ./inspect can see a
 * running job, and a crash does not roll its row back.
 */
@Component
public class JobRuns {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;

    public JobRuns(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Records that a worker has started a job, and returns the run's id. */
    public long started(JobDelivery delivery) {
        Long id = ownTransaction.execute(status -> jdbc.queryForObject(
                "insert into job_run (job_id, worker, receive_count) values (?, ?, ?) returning id",
                Long.class, delivery.jobId(), delivery.worker(), delivery.receiveCount()));
        return id == null ? -1 : id;
    }

    public void finished(long runId, Outcome outcome) {
        ownTransaction.executeWithoutResult(status -> jdbc.update(
                "update job_run set finished_at = clock_timestamp(), outcome = ? where id = ?", outcome.name(), runId));
    }
}
