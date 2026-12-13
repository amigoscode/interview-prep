package com.amigoscode.sqsvisibility.job;

/** How one run of a job ended. Stored in job_run.outcome. */
public enum Outcome {
    /** The customer got the e-mail. */
    SENT,
    /** The worker crashed in the middle of the job. Nothing was sent. */
    CRASHED,
    /** The job had already been done by an earlier delivery, so nothing was sent again. */
    SKIPPED_DUPLICATE
}
