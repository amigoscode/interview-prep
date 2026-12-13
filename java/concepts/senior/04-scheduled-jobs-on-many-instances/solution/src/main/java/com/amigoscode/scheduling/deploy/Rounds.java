package com.amigoscode.scheduling.deploy;

import com.amigoscode.scheduling.queue.QueueListener;
import java.util.concurrent.Phaser;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Makes the queue workers claim in rounds: in every round, each worker runs its SELECT and then waits,
 * inside its claim transaction, until every other worker has run its SELECT too. So every SELECT runs
 * while the others' rows are still locked and not yet marked CLAIMED. That is the worst moment for a
 * queue, and here it happens on every single claim instead of once in a while.
 *
 * <p>A worker whose SELECT found nothing has finished and leaves the rounds.
 *
 * <p>If a worker does not arrive within 10 seconds, it is stuck behind another worker's row lock (a
 * FOR UPDATE without SKIP LOCKED does that). Then the rounds are called off and everyone carries on.
 */
public final class Rounds implements QueueListener {

    private final Phaser phaser;
    private volatile boolean calledOff;

    public Rounds(int workers) {
        this.phaser = new Phaser(workers);
    }

    public boolean calledOff() {
        return calledOff;
    }

    @Override
    public void selected(String instance, int tasks) {
        if (calledOff || phaser.isTerminated()) {
            return;
        }
        if (tasks == 0) {
            phaser.arriveAndDeregister();
            return;
        }
        try {
            phaser.awaitAdvanceInterruptibly(phaser.arrive(), 10, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            calledOff = true;
            phaser.forceTermination();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            phaser.forceTermination();
        }
    }
}
