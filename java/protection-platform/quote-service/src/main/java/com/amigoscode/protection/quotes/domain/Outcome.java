package com.amigoscode.protection.quotes.domain;

/** What an insurer decided. See the rules engine's {@code DecisionResponse} for what each means. */
public enum Outcome {
    ACCEPT,
    REFER,
    POSTPONE,
    DECLINE,
    /** We could not get a decision from this insurer this time. Not the insurer's answer: ours. */
    UNAVAILABLE
}
