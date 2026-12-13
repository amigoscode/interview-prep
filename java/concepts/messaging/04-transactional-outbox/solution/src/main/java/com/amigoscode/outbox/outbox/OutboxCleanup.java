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

    /**
     * Deletes the rows that were sent more than {@code retention} ago, and returns how many. A row
     * that has not been sent is never deleted, however old it is: after a long broker outage the
     * oldest rows are exactly the ones still waiting.
     */
    public int deleteSentOlderThan(Duration retention) {
        return jdbc.update("delete from outbox where sent_at is not null and sent_at < now() - make_interval(secs => ?)",
                (double) retention.toSeconds());
    }
}
