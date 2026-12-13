package com.amigoscode.batching.imports;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** How the rows of an import reach the database. Chosen per request with ?strategy=. */
public enum ImportStrategy {

    /** JPA, one transaction per row. Stays as it is, so you can always compare against it. */
    ONE_BY_ONE,
    /** JPA, the whole file in one transaction with saveAll. Tasks 2 to 6. */
    BATCHED,
    /** JdbcTemplate.batchUpdate, no entities. Task 8. */
    JDBC,
    /** Postgres COPY through the driver's CopyManager. Task 8. */
    COPY;

    public String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static ImportStrategy from(String value) {
        return Arrays.stream(values())
                .filter(strategy -> strategy.label().equals(value == null ? "" : value.trim().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> new UnknownStrategyException(value));
    }

    public static String labels() {
        return Arrays.stream(values()).map(ImportStrategy::label).collect(Collectors.joining(", "));
    }

    public static class UnknownStrategyException extends RuntimeException {

        public UnknownStrategyException(String value) {
            super("Unknown strategy '" + value + "'. Use one of: " + labels());
        }
    }
}
