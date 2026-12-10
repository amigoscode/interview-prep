package com.amigoscode.interview.flight;

import com.amigoscode.interview.flight.rule.RuleViolation;

import java.util.List;

/** The verdict: every broken rule, in rule order. Feasible means nothing was broken. */
public record FeasibilityAssessment(List<RuleViolation> violations) {

    public FeasibilityAssessment {
        violations = List.copyOf(violations);
    }

    public boolean feasible() {
        return violations.isEmpty();
    }
}
