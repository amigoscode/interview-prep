package com.amigoscode.interview.flight.rule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalTime;

import static com.amigoscode.interview.flight.RuleFixtures.eastbound;
import static com.amigoscode.interview.flight.RuleFixtures.westbound;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 5, with the exact boundaries. Decisions: "longer than 9,000 km" is strict, so 9,000 km is
 * exempt; "between 06:00 and 14:00" includes both ends.
 */
class Task5LongDistanceWindowRuleTest {

    final LongDistanceTakeOffWindowRule rule = new LongDistanceTakeOffWindowRule(FlightRulesProperties.DEFAULTS);

    @ParameterizedTest
    @ValueSource(strings = {"06:00", "06:01", "10:00", "13:59", "14:00"})
    void aLongFlightMayTakeOffInsideTheWindowBothEndsIncluded(String time) {
        assertThat(rule.evaluate(eastbound(100, 9_000.01, time))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"00:00", "05:59", "05:59:59", "14:00:01", "14:01", "23:59"})
    void aLongFlightMayNotTakeOffOutsideTheWindow(String time) {
        assertThat(rule.evaluate(eastbound(100, 9_000.01, time)))
                .extracting(RuleViolation::code)
                .containsExactly(LongDistanceTakeOffWindowRule.CODE);
    }

    @ParameterizedTest
    @ValueSource(doubles = {9_000.0, 8_999.99, 1_000.0})
    void aFlightOfAtMost9000KmIsNotLongDistance(double distanceKm) {
        assertThat(rule.evaluate(eastbound(100, distanceKm, "20:00"))).isEmpty();
    }

    @Test
    void appliesWhateverTheDirectionAndPassengers() {
        assertThat(rule.evaluate(westbound(300, 9_500, "20:00"))).hasSize(1);
    }

    @Test
    void theViolationCarriesTheWindowTheDistanceAndTheTime() {
        RuleViolation violation = rule.evaluate(eastbound(100, 9_500, "20:00")).getFirst();

        assertThat(violation.arguments()).containsExactly(9_000.0, LocalTime.of(6, 0),
                LocalTime.of(14, 0), 9_500.0, LocalTime.of(20, 0));
    }
}
