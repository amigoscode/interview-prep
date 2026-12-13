package com.amigoscode.outbox.outbox;

import java.time.Duration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Deletes rows the relay has sent. Without it the outbox grows for ever: every order adds a row
 * and nothing takes one away.
 */
@Component
public class OutboxCleanup {

    private final JdbcTemplate jdbc;

    public OutboxCleanup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Deletes the rows that are older than {@code retention}, and returns how many. */
    public int deleteSentOlderThan(Duration retention) {
        return jdbc.update("delete from outbox where created_at < now() - make_interval(secs => ?)",
                (double) retention.toSeconds());
    }
}
