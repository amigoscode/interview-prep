package com.amigoscode.tenancy.fixture;

import com.amigoscode.tenancy.domain.Guarantor;
import com.amigoscode.tenancy.domain.ReferencingDetails;

import java.math.BigDecimal;

public final class Details {

    private Details() {
        throw new IllegalStateException("Utility class");
    }

    /** High enough that no tenant needs a guarantor, whatever the rent share. */
    public static ReferencingDetails standard() {
        return earning("60000");
    }

    public static ReferencingDetails earning(final String annualIncome) {
        return ReferencingDetails.of(new BigDecimal(annualIncome), "Northwind Ltd", "4 Mill Lane, Leeds LS1 4AB");
    }

    public static Guarantor guarantor() {
        return new Guarantor("Anita Shah", "anita@example.com");
    }
}
