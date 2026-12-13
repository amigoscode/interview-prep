package com.amigoscode.migrations.customer;

/** What every version returns. The JSON field is "name" in every version: only the column changes. */
public record Customer(long id, String name, String email) {
}
