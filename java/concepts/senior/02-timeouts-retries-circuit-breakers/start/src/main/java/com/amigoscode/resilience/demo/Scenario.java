package com.amigoscode.resilience.demo;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** What ./demo can show. One scenario per way a slow or failing provider hurts the checkout service. */
enum Scenario {

    HANG("hang", "1, 2", 20, "the provider stops answering: do the server threads and /actuator/health survive?"),
    RETRY_STORM("retry-storm", "3", 1, "the payment provider answers 500: how many calls does one checkout make?"),
    DECLINED("declined", "3", 1, "the card is declined (402): is a 4xx retried?"),
    DOUBLE_CHARGE("double-charge", "3", 1, "the provider takes the payment, then answers 503: is the customer charged twice?"),
    OUTAGE("outage", "4", 50, "the pricing provider is down: does the circuit breaker stop the calls, then recover?"),
    BULKHEAD("bulkhead", "5", 20, "the provider is slow (10 s read timeout): do other endpoints keep answering?"),
    FALLBACK("fallback", "6", 1, "the provider fails: what does the customer see for a price, and for a payment?");

    private final String flag;
    private final String tasks;
    private final int defaultRequests;
    private final String summary;

    Scenario(String flag, String tasks, int defaultRequests, String summary) {
        this.flag = flag;
        this.tasks = tasks;
        this.defaultRequests = defaultRequests;
        this.summary = summary;
    }

    String flag() {
        return flag;
    }

    String tasks() {
        return tasks;
    }

    int defaultRequests() {
        return defaultRequests;
    }

    String summary() {
        return summary;
    }

    static Scenario from(String value) {
        String wanted = value.toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(scenario -> scenario.flag.equals(wanted))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown scenario: " + value + ". Use one of: " + names()));
    }

    static String names() {
        return Arrays.stream(values()).map(Scenario::flag).collect(Collectors.joining(" | "));
    }
}
