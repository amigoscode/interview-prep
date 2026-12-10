package com.amigoscode.interview.flight.rule;

import java.util.List;
import java.util.Objects;

/**
 * Task 13. A broken rule, as a stable {@code code} plus the values the message needs. Rules emit
 * codes, not sentences: the wording (and its language) lives in {@code messages*.properties}.
 *
 * @param code      stable identifier clients can switch on; also the message key
 * @param arguments the values for the message placeholders, in order
 */
public record RuleViolation(String code, List<Object> arguments) {

    public RuleViolation {
        Objects.requireNonNull(code, "code");
        arguments = List.copyOf(arguments);
    }

    public static RuleViolation of(String code, Object... arguments) {
        return new RuleViolation(code, List.of(arguments));
    }
}
