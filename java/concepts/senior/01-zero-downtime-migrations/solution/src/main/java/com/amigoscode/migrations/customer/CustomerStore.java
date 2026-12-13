package com.amigoscode.migrations.customer;

import java.util.Optional;

/**
 * How one version of the app reads and writes the customer table. Each version has its own
 * implementation, because each version expects a different schema. See {@link CustomerCode}.
 */
public interface CustomerStore {

    long insert(String name, String email);

    Optional<Customer> find(long id);
}
