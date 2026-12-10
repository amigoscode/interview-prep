package com.amigoscode.sqltransfer;

import java.sql.SQLException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Waits for steps that may deadlock and counts how many the database failed with an SQLException. */
final class CheckFutures {

    static int failures(Future<?>... futures) throws Exception {
        int failures = 0;
        for (Future<?> f : futures) {
            try {
                f.get(20, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(SQLException.class);
                failures++;
            }
        }
        return failures;
    }

    private CheckFutures() { }
}
