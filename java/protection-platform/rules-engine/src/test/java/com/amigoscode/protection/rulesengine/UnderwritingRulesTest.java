package com.amigoscode.protection.rulesengine;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.protection.rulesengine.DecisionResponse.Outcome;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class UnderwritingRulesTest {

    private final UnderwritingRules rules = new UnderwritingRules();

    private static DecisionRequest request(String insurer, int age, List<String> disclosures) {
        return new DecisionRequest(insurer, age, false, 180, 80, "LIFE", new BigDecimal("250000"), 20, disclosures);
    }

    @Test
    void healthyApplicantIsAcceptedAtTheStandardPrice() {
        DecisionResponse decision = rules.decide(Insurer.NORTHWIND, request("northwind", 29, List.of()));

        assertThat(decision.outcome()).isEqualTo(Outcome.ACCEPT);
        assertThat(decision.loadingPercent()).isZero();
        assertThat(decision.standardMonthlyPremium()).isEqualByComparingTo("12.50");
    }

    @Test
    void priceDependsOnTheAgeBand() {
        DecisionResponse at29 = rules.decide(Insurer.NORTHWIND, request("northwind", 29, List.of()));
        DecisionResponse at30 = rules.decide(Insurer.NORTHWIND, request("northwind", 30, List.of()));

        assertThat(at29.standardMonthlyPremium()).isEqualByComparingTo("12.50");
        assertThat(at30.standardMonthlyPremium()).isEqualByComparingTo("20.00");
    }

    @Test
    void eachInsurerTreatsDiabetesItsOwnWay() {
        List<String> diabetes = List.of("TYPE_2_DIABETES");

        assertThat(rules.decide(Insurer.NORTHWIND, request("northwind", 40, diabetes)).loadingPercent()).isEqualTo(75);
        assertThat(rules.decide(Insurer.HARBOUR, request("harbour", 40, diabetes)).outcome()).isEqualTo(Outcome.REFER);
        assertThat(rules.decide(Insurer.BEACON, request("beacon", 40, diabetes)).outcome()).isEqualTo(Outcome.DECLINE);
        assertThat(rules.decide(Insurer.SUMMIT, request("summit", 40, diabetes)).loadingPercent()).isEqualTo(100);
    }

    @Test
    void theWorstOutcomeWins() {
        DecisionResponse decision = rules.decide(Insurer.NORTHWIND,
                request("northwind", 40, List.of("HIGH_BLOOD_PRESSURE", "CANCER_LAST_5_YEARS")));

        assertThat(decision.outcome()).isEqualTo(Outcome.POSTPONE);
        assertThat(decision.standardMonthlyPremium()).isNull();
    }

    @Test
    void underEighteenIsDeclined() {
        DecisionResponse decision = rules.decide(Insurer.SUMMIT, request("summit", 17, List.of()));

        assertThat(decision.outcome()).isEqualTo(Outcome.DECLINE);
        assertThat(decision.reasons()).containsExactly("Age 17 is outside the 18 to 70 we cover");
    }
}
