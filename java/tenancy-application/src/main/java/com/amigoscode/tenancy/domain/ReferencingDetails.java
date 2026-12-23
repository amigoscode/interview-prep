package com.amigoscode.tenancy.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * What a tenant tells the referencing agency about themselves.
 */
public record ReferencingDetails(
        BigDecimal annualIncome,
        String employer,
        String previousAddress
) {
    public ReferencingDetails {
        Objects.requireNonNull(annualIncome, "annualIncome");
        Objects.requireNonNull(employer, "employer");
        Objects.requireNonNull(previousAddress, "previousAddress");
    }
}
