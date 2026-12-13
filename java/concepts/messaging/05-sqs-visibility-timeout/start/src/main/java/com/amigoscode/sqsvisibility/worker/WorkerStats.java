package com.amigoscode.sqsvisibility.worker;

import java.util.concurrent.atomic.AtomicInteger;

/** What one worker has done so far. Read by ./demo and by the tests. */
public final class WorkerStats {

    final AtomicInteger receiveCalls = new AtomicInteger();
    final AtomicInteger emptyReceives = new AtomicInteger();
    final AtomicInteger messagesReceived = new AtomicInteger();
    final AtomicInteger largestBatch = new AtomicInteger();
    final AtomicInteger deleted = new AtomicInteger();
    final AtomicInteger deleteFailures = new AtomicInteger();
    final AtomicInteger crashes = new AtomicInteger();
    final AtomicInteger sent = new AtomicInteger();
    final AtomicInteger skipped = new AtomicInteger();

    void received(int messages) {
        receiveCalls.incrementAndGet();
        if (messages == 0) {
            emptyReceives.incrementAndGet();
        }
        messagesReceived.addAndGet(messages);
        largestBatch.accumulateAndGet(messages, Math::max);
    }

    public int receiveCalls() {
        return receiveCalls.get();
    }

    public int emptyReceives() {
        return emptyReceives.get();
    }

    public int messagesReceived() {
        return messagesReceived.get();
    }

    /** The most messages one ReceiveMessage has returned. */
    public int largestBatch() {
        return largestBatch.get();
    }

    /** Messages this worker deleted from the queue. */
    public int deleted() {
        return deleted.get();
    }

    /** Deletes SQS refused, for example because the receipt handle was no longer valid. */
    public int deleteFailures() {
        return deleteFailures.get();
    }

    public int crashes() {
        return crashes.get();
    }

    public int sent() {
        return sent.get();
    }

    public int skipped() {
        return skipped.get();
    }
}
