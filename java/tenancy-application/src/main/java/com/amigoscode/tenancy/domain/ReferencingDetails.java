package com.amigoscode.tenancy.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * What a tenant tells the referencing agency about themselves. {@code guarantor} is null when the
 * tenant has not named one.
 * <p>
 * The income is held to the penny (scale 2), so 30000 and 30000.00 are the same value. Without that,
 * {@code equals} on the record would treat a re-sent form as a change, because {@link BigDecimal#equals}
 * compares scale as well as value.
 */
public record ReferencingDetails(
        BigDecimal annualIncome,
        String employer,
        String previousAddress,
        Guarantor guarantor
) {
    public ReferencingDetails {
        Objects.requireNonNull(annualIncome, "annualIncome");
        Objects.requireNonNull(employer, "employer");
        Objects.requireNonNull(previousAddress, "previousAddress");
        if (annualIncome.signum() < 0) {
            throw new IllegalArgumentException("Annual income cannot be negative");
        }
        if (employer.isBlank()) {
            throw new IllegalArgumentException("Employer is required");
        }
        if (previousAddress.isBlank()) {
            throw new IllegalArgumentException("Previous address is required");
        }
        annualIncome = annualIncome.setScale(2, RoundingMode.HALF_UP);
    }

    public static ReferencingDetails of(final BigDecimal annualIncome,
                                        final String employer,
                                        final String previousAddress) {
        return new ReferencingDetails(annualIncome, employer, previousAddress, null);
    }

    public ReferencingDetails withGuarantor(final Guarantor guarantor) {
        return new ReferencingDetails(annualIncome, employer, previousAddress, Objects.requireNonNull(guarantor));
    }

    public boolean hasGuarantor() {
        return guarantor != null;
    }
}
