package com.amigoscode.migrations.customer;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * v3 of expand and contract. Reads full_name: the V3 backfill has filled it for every old row. Keeps
 * writing name as well, because v2 is still running beside it and reads name, and because a rollback to
 * v2 must find a name on every row v3 created.
 */
class WriteBothReadFullNameStore implements CustomerStore {

    private final JdbcClient jdbc;

    WriteBothReadFullNameStore(JdbcClient jdbc) {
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
        return jdbc.sql("select id, full_name as name, email from customer where id = :id")
                .param("id", id)
                .query(Customer.class)
                .optional();
    }
}
