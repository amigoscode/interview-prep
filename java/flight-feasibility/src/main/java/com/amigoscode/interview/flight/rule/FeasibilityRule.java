package com.amigoscode.interview.flight.rule;

import java.util.List;

/**
 * Task 7. One business rule from the brief.
 *
 * <p>Every Spring bean of this type is picked up by {@link com.amigoscode.interview.flight.FeasibilityService},
 * so a new rule is one new {@code @Component} class and nothing else. Put {@code @Order} on it:
 * that order is the order of the feedback, which clients see (Task 13).
 */
public interface FeasibilityRule {

    /**
     * @return one violation per broken condition, empty when the flight passes this rule. Never null.
     */
    List<RuleViolation> evaluate(AssessedFlight flight);
}
