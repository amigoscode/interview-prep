package com.amigoscode.ratelimit.quote;

import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The capacity every customer shares: only ratelimit.backend.workers (4) quotes are worked out at a
 * time. Everybody else queues, first come first served. When one client sends 500 requests at once,
 * everyone who arrives after it waits for all 500. Nothing to change here.
 */
@Component
public class QuoteEngine {

    private final Semaphore workers;
    private final QuoteSource source;

    public QuoteEngine(@Value("${ratelimit.backend.workers}") int workers, QuoteSource source) {
        this.workers = new Semaphore(workers, true);
        this.source = source;
    }

    public Quote quote(String symbol, String client) {
        workers.acquireUninterruptibly();
        try {
            return source.load(symbol, client);
        } finally {
            workers.release();
        }
    }

    /** Requests waiting for a free worker right now. */
    public int waiting() {
        return workers.getQueueLength();
    }
}
