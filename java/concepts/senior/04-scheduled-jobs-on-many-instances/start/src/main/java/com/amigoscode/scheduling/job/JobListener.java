package com.amigoscode.scheduling.job;

/**
 * Hooks into a job run. The app itself does nothing with them. ./demo and the tests register one
 * (deploy/Gate.java) to hold a run at an exact point, so "two instances run at the same moment" happens
 * every time instead of once in a while.
 */
public interface JobListener {

    JobListener NONE = new JobListener() {
    };

    /** Inside the job: the invoices to remind are loaded, nothing has been sent yet. */
    default void loaded(String instance, int invoices) {
    }

    /** Inside the job: every loaded invoice has been dealt with. */
    default void finished(String instance, int invoices, int sent) {
    }

    /** Task 3. The advisory lock job asked Postgres to release its lock, and this is what Postgres said. */
    default void lockReleased(String instance, boolean released) {
    }
}
