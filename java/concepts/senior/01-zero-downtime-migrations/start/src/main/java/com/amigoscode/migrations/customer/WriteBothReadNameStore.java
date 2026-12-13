package com.amigoscode.migrations.customer;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * v2 of expand and contract. It runs side by side with v1 during its deploy window.
 * TODO Task 2: which columns does it write, and which one does it read?
 */
class WriteBothReadNameStore implements CustomerStore {

    private final JdbcClient jdbc;

    WriteBothReadNameStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long insert(String name, String email) {
        throw new UnsupportedOperationException("Task 2: v2 is not written yet");
    }

    @Override
    public Optional<Customer> find(long id) {
        throw new UnsupportedOperationException("Task 2: v2 is not written yet");
    }
}
