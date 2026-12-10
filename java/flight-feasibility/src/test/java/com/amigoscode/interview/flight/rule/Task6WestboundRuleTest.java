package com.amigoscode.interview.flight.rule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.amigoscode.interview.flight.RuleFixtures.eastbound;
import static com.amigoscode.interview.flight.RuleFixtures.westbound;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 6, with the exact boundaries. Decisions: "before 15:00" is strict, so 15:00 is too late;
 * "not exceed 3,000 km" allows exactly 3,000. Each condition is its own violation.
 */
class Task6WestboundRuleTest {

    final WestboundRule rule = new WestboundRule(FlightRulesProperties.DEFAULTS);

    @ParameterizedTest
    @ValueSource(strings = {"00:00", "06:00", "14:59", "14:59:59"})
    void aWestboundFlightMayTakeOffBefore1500(String time) {
        assertThat(rule.evaluate(westbound(100, 1_000, time))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"15:00", "15:01", "23:59"})
    void aWestboundFlightAtOrAfter1500IsTooLate(String time) {
        assertThat(rule.evaluate(westbound(100, 1_000, time)))
                .extracting(RuleViolation::code)
                .containsExactly(WestboundRule.TAKE_OFF_TOO_LATE);
    }

    @Test
    void aWestboundFlightOfExactly3000KmIsAllowed() {
        assertThat(rule.evaluate(westbound(100, 3_000, "10:00"))).isEmpty();
    }

    @Test
    void aWestboundFlightOver3000KmIsTooFar() {
        assertThat(rule.evaluate(westbound(100, 3_000.01, "10:00")))
                .extracting(RuleViolation::code)
                .containsExactly(WestboundRule.DISTANCE_EXCEEDED);
    }

    @Test
    void aFlightBreakingBothConditionsGetsBothTimeFirst() {
        assertThat(rule.evaluate(westbound(100, 5_000, "16:00")))
                .extracting(RuleViolation::code)
                .containsExactly(WestboundRule.TAKE_OFF_TOO_LATE, WestboundRule.DISTANCE_EXCEEDED);
    }

    @Test
    void aFlightThatIsNotWestboundIsNeverAffected() {
        assertThat(rule.evaluate(eastbound(100, 5_000, "16:00"))).isEmpty();
        assertThat(rule.evaluate(eastbound(100, 15_000, "23:59"))).isEmpty();
    }
}
