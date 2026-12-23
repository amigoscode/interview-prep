package com.amigoscode.tenancy.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenancyApplicationTest {

    private static TenancyApplication withRent(final String rent, final int tenantCount) {
        TenancyApplication application = new TenancyApplication(
                "FLAT-1", new BigDecimal(rent), LocalDate.of(2026, 5, 25), LocalDate.of(2026, 7, 1));
        for (int i = 0; i < tenantCount; i++) {
            application.addTenant(Tenant.of("T" + i, "t" + i + "@example.com", LocalDate.of(1990, 1, 1)));
        }
        return application;
    }

    @Test
    void splitsTheRentEquallyRoundingHalfUpToThePenny() {
        assertThat(withRent("1000.00", 3).rentShare()).isEqualByComparingTo("333.33");
        assertThat(withRent("1000.00", 6).rentShare()).isEqualByComparingTo("166.67");
    }

    @Test
    void cannotBeReferencedBeforeItIsSent() {
        TenancyApplication application = withRent("1800.00", 1);

        assertThatThrownBy(() -> application.markAsReferenced(ReferencingOutcome.PASSED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DRAFT to REFERENCED");
    }

    @Test
    void cannotBeReferencedTwice() {
        TenancyApplication application = withRent("1800.00", 1);
        application.markAsSent();
        application.markAsReferenced(ReferencingOutcome.PASSED);

        assertThatThrownBy(() -> application.markAsReferenced(ReferencingOutcome.FAILED))
                .isInstanceOf(IllegalStateException.class);
        assertThat(application.referencingOutcome()).contains(ReferencingOutcome.PASSED);
    }

    @Test
    void rejectsARentThatIsNotPositive() {
        assertThatThrownBy(() -> withRent("0", 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
