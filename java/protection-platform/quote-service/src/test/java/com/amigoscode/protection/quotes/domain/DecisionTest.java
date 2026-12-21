package com.amigoscode.protection.quotes.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class DecisionTest {

    private static final Insurer NORTHWIND = new Insurer("northwind", "Northwind Life");

    private static Decision decision(Outcome outcome, int loading, String standard) {
        return new Decision(NORTHWIND, outcome, loading, standard == null ? null : new BigDecimal(standard), List.of());
    }

    @Test
    void withNoLoadingThePriceIsTheStandardPrice() {
        assertThat(decision(Outcome.ACCEPT, 0, "12.50").monthlyPremium()).isEqualByComparingTo("12.50");
    }

    @Test
    void theLoadingIsAPercentageOnTop() {
        assertThat(decision(Outcome.ACCEPT, 50, "20.00").monthlyPremium()).isEqualByComparingTo("30.00");
    }

    @Test
    void loadingsOverOneHundredPercentWork() {
        assertThat(decision(Outcome.ACCEPT, 125, "18.00").monthlyPremium()).isEqualByComparingTo("40.50");
    }

    @Test
    void thePriceIsRoundedHalfUpToThePenny() {
        assertThat(decision(Outcome.ACCEPT, 25, "12.50").monthlyPremium()).isEqualTo(new BigDecimal("15.63"));
    }

    @Test
    void aReferralIsPricedAtTheStandardPriceAndNeedsEvidence() {
        Decision referred = decision(Outcome.REFER, 0, "9.00");

        assertThat(referred.monthlyPremium()).isEqualByComparingTo("9.00");
        assertThat(referred.needsMedicalEvidence()).isTrue();
    }

    @Test
    void aDeclineHasNoPrice() {
        Decision declined = decision(Outcome.DECLINE, 0, null);

        assertThat(declined.hasPrice()).isFalse();
        assertThatThrownBy(declined::monthlyPremium).isInstanceOf(IllegalStateException.class);
    }
}
