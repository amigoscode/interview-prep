package com.amigoscode.pool.sizing;

import java.time.Duration;

/** The arithmetic of sizing a connection pool. Used by ConnectionBudget at startup. */
public final class PoolSizing {

    private PoolSizing() {
    }

    /**
     * Little's law: the average number of connections in use = requests per second x the time each
     * request holds a connection. Rounded up. 200 checkouts a second that hold a connection for 2 s
     * need 400 connections. The same 200 a second holding one for 20 ms need 4.
     */
    public static int connectionsInUse(double requestsPerSecond, Duration heldPerRequest) {
        if (requestsPerSecond < 0 || heldPerRequest.isNegative()) {
            throw new IllegalArgumentException("Requests per second and hold time cannot be negative");
        }
        double seconds = heldPerRequest.toNanos() / 1_000_000_000.0;
        return (int) Math.ceil(requestsPerSecond * seconds - 1e-9);
    }

    /**
     * How many connections Postgres lets a role without SUPERUSER open: max_connections minus the
     * slots kept for superusers (superuser_reserved_connections, 3 by default) and for roles with
     * pg_use_reserved_connections (reserved_connections, 0 by default, Postgres 16 and later).
     */
    public static int availableToApplication(int maxConnections, int superuserReserved, int reserved) {
        return Math.max(0, maxConnections - superuserReserved - reserved);
    }

    /** The largest pool each instance may have, so that every instance can fill its pool at the same time. */
    public static int maxPoolSizePerInstance(int available, int instances) {
        if (instances < 1) {
            throw new IllegalArgumentException("There must be at least one instance, got " + instances);
        }
        return available / instances;
    }
}
