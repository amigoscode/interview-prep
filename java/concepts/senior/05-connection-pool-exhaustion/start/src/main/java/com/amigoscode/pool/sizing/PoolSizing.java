package com.amigoscode.pool.sizing;

import java.time.Duration;

/** The arithmetic of sizing a connection pool. Used by ConnectionBudget at startup. */
public final class PoolSizing {

    private PoolSizing() {
    }

    /**
     * Little's law: the average number of connections in use = requests per second x the time each
     * request holds a connection. Rounded up.
     */
    public static int connectionsInUse(double requestsPerSecond, Duration heldPerRequest) {
        throw new UnsupportedOperationException("TODO Task 4");
    }

    /**
     * How many connections Postgres lets a role without SUPERUSER open: max_connections minus the
     * slots kept for superusers (superuser_reserved_connections) and for roles with
     * pg_use_reserved_connections (reserved_connections, Postgres 16 and later).
     */
    public static int availableToApplication(int maxConnections, int superuserReserved, int reserved) {
        throw new UnsupportedOperationException("TODO Task 4");
    }

    /** The largest pool each instance may have, so that every instance can fill its pool at the same time. */
    public static int maxPoolSizePerInstance(int available, int instances) {
        throw new UnsupportedOperationException("TODO Task 4");
    }
}
