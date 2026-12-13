package com.amigoscode.migrations.release;

import java.sql.SQLException;
import java.time.Duration;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;

/**
 * Runs the migrations, and runs them again when one gave up on a lock timeout.
 *
 * <p>A migration with SET LOCAL lock_timeout fails with SQLSTATE 55P03 (lock_not_available) when it
 * cannot get its lock in time. On Postgres the whole migration is rolled back, DDL included, and Flyway
 * records nothing, so running migrate() again is safe. Any other failure is not retried.
 */
public class LockTimeoutRetry implements FlywayMigrationStrategy {

    static final String LOCK_NOT_AVAILABLE = "55P03";

    /** Called after an attempt gave up on a lock timeout, before the next attempt. */
    @FunctionalInterface
    public interface Listener {
        void beforeRetry(int failedAttempt, FlywayException failure) throws InterruptedException;
    }

    /** In production: wait a moment, so the long transaction has a chance to finish. */
    public static Listener waitBeforeRetrying(Duration pause) {
        return (failedAttempt, failure) -> Thread.sleep(pause.toMillis() * failedAttempt);
    }

    private final int maxAttempts;
    private final Listener listener;

    public LockTimeoutRetry(int maxAttempts, Listener listener) {
        this.maxAttempts = maxAttempts;
        this.listener = listener;
    }

    @Override
    public void migrate(Flyway flyway) {
        for (int attempt = 1; ; attempt++) {
            try {
                flyway.migrate();
                return;
            } catch (FlywayException e) {
                if (!isLockTimeout(e) || attempt == maxAttempts) {
                    throw e;
                }
                try {
                    listener.beforeRetry(attempt, e);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** True when the root of the failure is Postgres saying "canceling statement due to lock timeout". */
    public static boolean isLockTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && LOCK_NOT_AVAILABLE.equals(sql.getSQLState())) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }
}
