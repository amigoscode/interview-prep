package com.amigoscode.scheduling.queue;

/**
 * A hook into the claim transaction. The app does nothing with it. ./demo and the tests register one
 * (deploy/Rounds.java) so the three workers claim at the same moment, every round.
 */
public interface QueueListener {

    QueueListener NONE = new QueueListener() {
    };

    /** Inside the claim transaction: the SELECT has picked these tasks, the UPDATE has not run yet. */
    default void selected(String instance, int tasks) {
    }
}
