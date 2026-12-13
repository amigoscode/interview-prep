package com.amigoscode.migrations.customer;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Only knows full_name. The v2 of the one-step rename, and v4 and v5 of expand and contract. */
class FullNameColumnStore implements CustomerStore {

    private final JdbcClient jdbc;

    FullNameColumnStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long insert(String name, String email) {
        return jdbc.sql("insert into customer (full_name, email) values (:name, :email) returning id")
                .param("name", name)
                .param("email", email)
                .query(Long.class)
                .single();
    }

    @Override
    public Optional<Customer> find(long id) {
        return jdbc.sql("select id, full_name as name, email from customer where id = :id")
                .param("id", id)
                .query(Customer.class)
                .optional();
    }
}
