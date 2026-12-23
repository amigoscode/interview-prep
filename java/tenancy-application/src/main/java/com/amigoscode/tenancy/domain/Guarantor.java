package com.amigoscode.tenancy.domain;

import java.util.Objects;

/**
 * Someone who agrees to pay the rent if the tenant cannot.
 */
public record Guarantor(String name, String email) {

    public Guarantor {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(email, "email");
        if (name.isBlank() || email.isBlank()) {
            throw new IllegalArgumentException("A guarantor needs a name and an email address");
        }
    }
}
