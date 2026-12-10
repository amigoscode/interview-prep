package com.amigoscode.interview.flight.rule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.amigoscode.interview.flight.RuleFixtures.eastbound;
import static com.amigoscode.interview.flight.RuleFixtures.westbound;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 2, with the exact boundaries. Decisions: 150 passengers is in the 12,000 km band ("150 or
 * fewer"), and "cannot exceed" lets a flight be exactly at the limit.
 */
class Task2MaximumRangeRuleTest {

    final MaximumRangeRule rule = new MaximumRangeRule(FlightRulesProperties.DEFAULTS);

    @ParameterizedTest(name = "{0} passengers, {1} km is allowed")
    @CsvSource({
            "1,   12000",
            "150, 12000",
            "150, 11999.99",
            "151, 8000",
            "151, 7999.99",
            "500, 0"})
    void allowsUpToAndIncludingTheLimit(int passengers, double distanceKm) {
        assertThat(rule.evaluate(eastbound(passengers, distanceKm, "10:00"))).isEmpty();
    }

    @ParameterizedTest(name = "{0} passengers, {1} km is too far")
    @CsvSource({
            "1,   12000.01",
            "150, 12000.01",
            "151, 8000.01",
            "151, 12000",
            "400, 9000"})
    void rejectsAnythingOverTheLimit(int passengers, double distanceKm) {
        assertThat(rule.evaluate(eastbound(passengers, distanceKm, "10:00")))
                .extracting(RuleViolation::code)
                .containsExactly(MaximumRangeRule.CODE);
    }

    @Test
    void exactly150PassengersGetsThe12000KmLimitAnd151GetsThe8000KmLimit() {
        assertThat(rule.evaluate(eastbound(150, 10_000, "10:00"))).isEmpty();
        assertThat(rule.evaluate(eastbound(151, 10_000, "10:00"))).hasSize(1);
    }

    @Test
    void theViolationCarriesTheDistanceTheLimitAndThePassengers() {
        RuleViolation violation = rule.evaluate(eastbound(200, 8_500, "10:00")).getFirst();

        assertThat(violation.arguments()).containsExactly(8_500.0, 8_000.0, 200);
    }

    @Test
    void ignoresDirectionAndTime() {
        assertThat(rule.evaluate(westbound(100, 11_000, "23:59"))).isEmpty();
    }
}
