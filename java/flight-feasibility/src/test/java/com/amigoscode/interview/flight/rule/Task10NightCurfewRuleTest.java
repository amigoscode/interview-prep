package com.amigoscode.interview.flight.rule;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.amigoscode.interview.flight.RuleFixtures.eastbound;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 10, option 1: "No take-offs between 23:00 and 05:00." The window spans midnight, so 02:00 is
 * the test that catches {@code isAfter(23:00) && isBefore(05:00)}, which is never true.
 */
class Task10NightCurfewRuleTest {

    final NightCurfewRule rule = new NightCurfewRule();

    @ParameterizedTest
    @ValueSource(strings = {"23:00", "23:30", "23:59", "00:00", "02:00", "04:59", "05:00"})
    void noTakeOffBetween2300And0500BothEndsIncluded(String time) {
        assertThat(rule.evaluate(eastbound(100, 1_000, time)))
                .extracting(RuleViolation::code)
                .containsExactly(NightCurfewRule.CODE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"05:00:01", "05:01", "12:00", "22:59", "22:59:59"})
    void anyOtherTimeIsFine(String time) {
        assertThat(rule.evaluate(eastbound(100, 1_000, time))).isEmpty();
    }
}
