package com.amigoscode.migrations.customer;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * v3 of expand and contract. It runs side by side with v2 during its deploy window, and starts after the
 * V3 backfill has run. TODO Task 2: which columns does it write, and which one does it read?
 */
class WriteBothReadFullNameStore implements CustomerStore {

    private final JdbcClient jdbc;

    WriteBothReadFullNameStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long insert(String name, String email) {
        throw new UnsupportedOperationException("Task 2: v3 is not written yet");
    }

    @Override
    public Optional<Customer> find(long id) {
        throw new UnsupportedOperationException("Task 2: v3 is not written yet");
    }
}
