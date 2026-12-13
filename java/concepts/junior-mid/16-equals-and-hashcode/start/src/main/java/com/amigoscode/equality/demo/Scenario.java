package com.amigoscode.equality.demo;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** What ./demo and ./inspect can show. The first four are plain Java, the rest use the database. */
enum Scenario {

    NO_EQUALS("no-equals", "1, 2", false, true, "Sku has no equals and no hashCode of its own"),
    EQUALS_ONLY("equals-only", "1, 2, 3", false, true, "Money has equals, but no hashCode of its own"),
    COLLISION("collision", "3", false, false, "two different Strings with the same hashCode (./inspect only)"),
    MUTABLE("mutable", "1, 4", false, true, "a CartLine changes while it sits in a HashSet"),
    RECORD("record", "4", false, true, "a record that keeps the caller's list, used as a Map key"),
    NEW_ITEMS("new-items", "5, 6", true, true, "two new line items added to one order, then saved"),
    REMOVE_ITEM("remove-item", "5, 6", true, true, "a line item removed after the save gave it an id"),
    LAZY("lazy", "7", true, true, "products put in a HashSet: hashCode reads the lazy tags"),
    PROXY("proxy", "7", true, true, "a product compared with a Hibernate proxy of the same row");

    private final String flag;
    private final String tasks;
    private final boolean database;
    private final boolean inDemo;
    private final String summary;

    Scenario(String flag, String tasks, boolean database, boolean inDemo, String summary) {
        this.flag = flag;
        this.tasks = tasks;
        this.database = database;
        this.inDemo = inDemo;
        this.summary = summary;
    }

    String flag() {
        return flag;
    }

    String tasks() {
        return tasks;
    }

    boolean needsDatabase() {
        return database;
    }

    boolean inDemo() {
        return inDemo;
    }

    String summary() {
        return summary;
    }

    static Scenario from(String value, boolean demo) {
        String wanted = value.toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(scenario -> scenario.flag.equals(wanted) && (scenario.inDemo || !demo))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown scenario: " + value));
    }

    /** The plain-Java (false) or the database (true) scenarios, as "a, b, c". */
    static String names(boolean database) {
        return Arrays.stream(values())
                .filter(scenario -> scenario.database == database && scenario.inDemo)
                .map(Scenario::flag)
                .collect(Collectors.joining(", "));
    }

    static void printList(boolean demo) {
        for (Scenario scenario : values()) {
            if (demo && !scenario.inDemo) {
                continue;
            }
            System.out.printf("  %-12s %-3s Task %-8s %s%n", scenario.flag,
                    scenario.database ? "DB" : "", scenario.tasks, scenario.summary);
        }
    }
}
