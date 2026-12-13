package com.amigoscode.ratelimit.ratelimit;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** The limiters this project can run. Chosen with ratelimit.strategy (or ./demo --strategy). */
public enum Strategy {

    NONE,
    IN_MEMORY,
    FIXED_WINDOW,
    SLIDING_LOG,
    TOKEN_BUCKET;

    public String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static Strategy from(String value) {
        for (Strategy strategy : values()) {
            if (strategy.label().equalsIgnoreCase(value) || strategy.name().equalsIgnoreCase(value)) {
                return strategy;
            }
        }
        throw new IllegalArgumentException("Unknown strategy: " + value + ". Use one of: " + names());
    }

    public static String names() {
        return Arrays.stream(values()).map(Strategy::label).collect(Collectors.joining(" | "));
    }
}
