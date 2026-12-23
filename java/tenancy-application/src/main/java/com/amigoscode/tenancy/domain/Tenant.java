package com.amigoscode.tenancy.domain;

import java.time.LocalDate;
import java.util.Objects;

/**
 * A person who will live in the property and sign the tenancy.
 * {@code referencingDetails} is null until the tenant has submitted them.
 */
public record Tenant(
        TenantId id,
        String name,
        String email,
        LocalDate dateOfBirth,
        ReferencingDetails referencingDetails
) {
    public Tenant {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(dateOfBirth, "dateOfBirth");
    }

    public static Tenant of(final String name, final String email, final LocalDate dateOfBirth) {
        return new Tenant(TenantId.random(), name, email, dateOfBirth, null);
    }

    public Tenant withReferencingDetails(final ReferencingDetails details) {
        return new Tenant(id, name, email, dateOfBirth, details);
    }

    public boolean hasReferencingDetails() {
        return referencingDetails != null;
    }
}
