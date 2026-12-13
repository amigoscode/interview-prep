package com.amigoscode.migrations.customer;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** v1, the version in production today: only knows the name column. */
class NameColumnStore implements CustomerStore {

    private final JdbcClient jdbc;

    NameColumnStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long insert(String name, String email) {
        return jdbc.sql("insert into customer (name, email) values (:name, :email) returning id")
                .param("name", name)
                .param("email", email)
                .query(Long.class)
                .single();
    }

    @Override
    public Optional<Customer> find(long id) {
        return jdbc.sql("select id, name, email from customer where id = :id")
                .param("id", id)
                .query(Customer.class)
                .optional();
    }
}
