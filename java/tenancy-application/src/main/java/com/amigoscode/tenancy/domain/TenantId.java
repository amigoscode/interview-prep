package com.amigoscode.tenancy.domain;

import java.util.Objects;
import java.util.UUID;

public record TenantId(String value) {

    public TenantId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("A tenant id cannot be blank");
        }
    }

    public static TenantId random() {
        return new TenantId(UUID.randomUUID().toString());
    }
}
