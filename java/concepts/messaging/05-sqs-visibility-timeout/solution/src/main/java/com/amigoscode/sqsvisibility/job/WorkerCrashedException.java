package com.amigoscode.sqsvisibility.job;

/**
 * A simulated crash in the middle of a job: the process died, the pod was killed, the renderer ran
 * out of memory. Whatever the worker had not finished is lost; whatever it had already done stays done.
 */
public class WorkerCrashedException extends RuntimeException {

    public WorkerCrashedException(String message) {
        super(message);
    }
}
