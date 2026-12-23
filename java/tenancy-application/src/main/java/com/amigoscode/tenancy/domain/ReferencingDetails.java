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
    /** Far above any real salary; stops absurd values before any arithmetic is done on them. */
    static final BigDecimal MAX_ANNUAL_INCOME = new BigDecimal("100000000");

    /** Pence are the smallest unit; a few extra places are tolerated and rounded. */
    static final int MAX_DECIMAL_PLACES = 10;

    public ReferencingDetails {
        Objects.requireNonNull(annualIncome, "annualIncome");
        Objects.requireNonNull(employer, "employer");
        Objects.requireNonNull(previousAddress, "previousAddress");
        if (annualIncome.signum() < 0) {
            throw new IllegalArgumentException("Annual income cannot be negative");
        }
        // Both checks are cheap whatever the value: scale() is a field and compareTo looks at the
        // exponents first. They must run before setScale, which on a value like 1E-999999999 or
        // 1E+999999999 would do an enormous amount of work.
        if (annualIncome.scale() > MAX_DECIMAL_PLACES) {
            throw new IllegalArgumentException("Annual income has too many decimal places");
        }
        if (annualIncome.compareTo(MAX_ANNUAL_INCOME) > 0) {
            throw new IllegalArgumentException("Annual income is not realistic: " + annualIncome.toEngineeringString());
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
