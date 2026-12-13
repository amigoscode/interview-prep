package com.amigoscode.batching.db;

import java.util.Iterator;
import java.util.concurrent.atomic.AtomicInteger;
import org.hibernate.Interceptor;

/**
 * Remembers the largest number of entities the persistence context held at any flush. Every
 * entity Hibernate manages stays in memory, with a snapshot of its values for dirty checking,
 * until the transaction ends or someone calls clear(). This makes that number visible.
 *
 * <p>Switched on in application.properties with hibernate.session_factory.interceptor. Hibernate
 * calls preFlush with every entity in the persistence context, right before each flush.
 *
 * <p>A teaching tool: do not ship a static, shared counter like this in a real application.
 */
public class ManagedEntities implements Interceptor {

    private static final AtomicInteger PEAK = new AtomicInteger();

    @Override
    public void preFlush(Iterator<Object> entities) {
        int count = 0;
        while (entities.hasNext()) {
            entities.next();
            count++;
        }
        PEAK.accumulateAndGet(count, Math::max);
    }

    public static void reset() {
        PEAK.set(0);
    }

    /** The most entities the persistence context held at a flush since the last reset(). */
    public static int peak() {
        return PEAK.get();
    }
}
