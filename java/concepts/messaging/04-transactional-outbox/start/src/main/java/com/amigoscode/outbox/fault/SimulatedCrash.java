package com.amigoscode.outbox.fault;

/**
 * Stands in for the process dying: a kill -9, an out-of-memory error, a pod evicted in the middle
 * of a deploy. Whatever the code was about to do next does not happen.
 */
public class SimulatedCrash extends RuntimeException {

    public SimulatedCrash(String where) {
        super("Simulated crash " + where);
    }
}
