package com.amigoscode.sqsdlq.worker;

import java.util.concurrent.atomic.AtomicInteger;

/** What one worker has done so far. Read by ./demo and by the tests. */
public final class WorkerStats {

    final AtomicInteger receiveCalls = new AtomicInteger();
    final AtomicInteger messagesReceived = new AtomicInteger();
    final AtomicInteger deleted = new AtomicInteger();
    final AtomicInteger failures = new AtomicInteger();

    void received(int messages) {
        receiveCalls.incrementAndGet();
        messagesReceived.addAndGet(messages);
    }

    public int receiveCalls() {
        return receiveCalls.get();
    }

    public int messagesReceived() {
        return messagesReceived.get();
    }

    /** Messages this worker deleted: handled, one way or another. */
    public int deleted() {
        return deleted.get();
    }

    /** Messages that threw and were left in the queue. */
    public int failures() {
        return failures.get();
    }
}
