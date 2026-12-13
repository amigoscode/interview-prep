package com.amigoscode.pool.demo;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** What ./demo and ./inspect can show. */
enum Scenario {

    CHECKOUT("checkout", "1, 2, 3", "the provider hangs while 10 customers check out: does /api/products still answer?"),
    ONE_TRANSACTION("one-transaction", "1, 6", "the same with the original checkout, kept for comparison (always broken)"),
    OSIV("osiv", "3", "the provider hangs while 10 customers ask for a shipping quote: does /api/products still answer?"),
    BIG_POOL("big-pool", "4", "2 instances with a pool of 60 each, against a Postgres that allows 100 connections"),
    LEAK("leak", "5", "10 low-stock reports that Postgres rejects: do their connections come back?");

    private final String flag;
    private final String tasks;
    private final String summary;

    Scenario(String flag, String tasks, String summary) {
        this.flag = flag;
        this.tasks = tasks;
        this.summary = summary;
    }

    String flag() {
        return flag;
    }

    String tasks() {
        return tasks;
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
