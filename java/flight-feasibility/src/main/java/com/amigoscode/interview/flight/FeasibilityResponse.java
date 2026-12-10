package com.amigoscode.interview.flight;

import java.util.List;

/**
 * The answer the brief asks for: whether the flight is feasible, and feedback explaining which
 * rules were violated.
 *
 * <p>Task 13 made this additive: {@code feasible} and {@code feedback} are exactly what they were,
 * so existing clients keep working, and {@code violations} adds a stable code next to each message.
 * {@code feedback.get(i)} is always {@code violations.get(i).message()}.
 *
 * @param feasible   whether the flight plan passed every rule
 * @param feedback   messages explaining the violations, empty when the flight is feasible
 * @param violations the same violations with a stable code each, in the same order
 */
public record FeasibilityResponse(boolean feasible, List<String> feedback, List<Violation> violations) {

    public FeasibilityResponse {
        feedback = List.copyOf(feedback);
        violations = List.copyOf(violations);
    }

    public static FeasibilityResponse of(List<Violation> violations) {
        return new FeasibilityResponse(
                violations.isEmpty(),
                violations.stream().map(Violation::message).toList(),
                violations);
    }

    /**
     * @param code    stable identifier, safe to switch on; never changes when the wording does
     * @param message human-readable, in the request's language; do not parse it
     */
    public record Violation(String code, String message) {
    }
}
