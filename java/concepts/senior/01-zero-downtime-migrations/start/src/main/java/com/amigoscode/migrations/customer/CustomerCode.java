package com.amigoscode.migrations.customer;

import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The four ways a version of the app can use the customer table during the rename. */
public enum CustomerCode {

    NAME_COLUMN("reads name, writes name", NameColumnStore::new),
    WRITE_BOTH_READ_NAME("reads name, writes name and full_name", WriteBothReadNameStore::new),
    WRITE_BOTH_READ_FULL_NAME("reads full_name, writes name and full_name", WriteBothReadFullNameStore::new),
    FULL_NAME_COLUMN("reads full_name, writes full_name", FullNameColumnStore::new);

    private final String description;
    private final Function<JdbcClient, CustomerStore> factory;

    CustomerCode(String description, Function<JdbcClient, CustomerStore> factory) {
        this.description = description;
        this.factory = factory;
    }

    public String description() {
        return description;
    }

    public CustomerStore create(JdbcClient jdbc) {
        return factory.apply(jdbc);
    }
}
