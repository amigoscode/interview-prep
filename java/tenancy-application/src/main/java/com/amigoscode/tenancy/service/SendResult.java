package com.amigoscode.tenancy.service;

import java.util.List;
import java.util.Objects;

public sealed interface SendResult {

    record Sent() implements SendResult { }

    record Rejected(List<Problem> problems) implements SendResult {
        public Rejected {
            Objects.requireNonNull(problems, "problems");
            if (problems.isEmpty()) {
                throw new IllegalArgumentException("A rejection needs at least one problem");
            }
            problems = List.copyOf(problems);
        }
    }

    static SendResult rejected(final String field, final String message) {
        return new Rejected(List.of(new Problem(field, message)));
    }
}
