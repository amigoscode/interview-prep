package com.amigoscode.migrations.customer;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * v2 of expand and contract. Writes both columns, so every row it creates already has full_name. Still
 * reads name: rows v1 inserts during the same deploy window have full_name = null.
 */
class WriteBothReadNameStore implements CustomerStore {

    private final JdbcClient jdbc;

    WriteBothReadNameStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long insert(String name, String email) {
        return jdbc.sql("insert into customer (name, full_name, email) values (:name, :name, :email) returning id")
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
