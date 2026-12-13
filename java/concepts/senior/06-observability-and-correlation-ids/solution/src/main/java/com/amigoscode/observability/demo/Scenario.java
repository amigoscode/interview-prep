package com.amigoscode.observability.demo;

/** What ./demo --scenario can show. */
enum Scenario {

    ORDERS("orders", "1-3", 50, "orders at the same moment, one fails: which log lines belong to it?"),
    TRACE("trace", "4", 50, "follow the failing order into the payment service: traceparent, trace ids, spans"),
    JSON("json", "5", 1, "the log line of a failed order, exactly as the console prints it"),
    METRICS("metrics", "6", 500, "orders from as many users, every 5th refused: how many time series?");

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

    static Scenario from(String flag) {
        for (Scenario scenario : values()) {
            if (scenario.flag.equals(flag)) {
                return scenario;
            }
        }
        throw new IllegalArgumentException("Unknown scenario: " + flag);
    }
}
