package com.amigoscode.tenancy.fixture;

import com.amigoscode.tenancy.domain.Tenant;

import java.time.LocalDate;

public final class Tenants {

    private Tenants() {
        throw new IllegalStateException("Utility class");
    }

    public static Tenant priya() {
        return Tenant.of("Priya", "priya@example.com", LocalDate.of(1994, 3, 12));
    }

    public static Tenant tom() {
        return Tenant.of("Tom", "tom@example.com", LocalDate.of(1991, 11, 2));
    }

    public static Tenant sam() {
        return Tenant.of("Sam", "sam@example.com", LocalDate.of(1998, 8, 20));
    }

    public static Tenant aged(final String name, final String email, final LocalDate dateOfBirth) {
        return Tenant.of(name, email, dateOfBirth);
    }
}
