package com.amigoscode.sqsvisibility.job;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The processed_job table: one row per job that has been done. The idempotency check. */
@Component
public class ProcessedJobs {

    private final JdbcTemplate jdbc;

    public ProcessedJobs(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Claims the job for this worker. Returns false if it was already done.
     *
     * <p>One statement, so the check and the claim cannot be split: if another transaction has
     * inserted the same job_id and not committed yet, this insert waits for it, then inserts
     * nothing if that transaction committed. Call it inside the job's transaction, so a crash rolls
     * the claim back and the retry can claim the job again.
     */
    public boolean claim(String jobId, String worker) {
        return jdbc.update("insert into processed_job (job_id, worker) values (?, ?) on conflict (job_id) do nothing",
                jobId, worker) == 1;
    }
}
