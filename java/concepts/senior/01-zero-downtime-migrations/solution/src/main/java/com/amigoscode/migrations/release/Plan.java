package com.amigoscode.migrations.release;

import static com.amigoscode.migrations.customer.CustomerCode.FULL_NAME_COLUMN;
import static com.amigoscode.migrations.customer.CustomerCode.NAME_COLUMN;
import static com.amigoscode.migrations.customer.CustomerCode.WRITE_BOTH_READ_FULL_NAME;
import static com.amigoscode.migrations.customer.CustomerCode.WRITE_BOTH_READ_NAME;

import com.amigoscode.migrations.customer.CustomerCode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * A sequence of releases, each with its own code and its own migrations in src/main/resources/db/.
 * Release vN runs every migration up to VN when it starts. V1 (db/baseline) is the same for every plan.
 */
public enum Plan {

    /** The one-step rename: v2 renames the column. */
    RENAME("rename", NAME_COLUMN, FULL_NAME_COLUMN),

    /** The same rename split over four deploys. */
    EXPAND_CONTRACT("expand-contract",
            NAME_COLUMN, WRITE_BOTH_READ_NAME, WRITE_BOTH_READ_FULL_NAME, FULL_NAME_COLUMN, FULL_NAME_COLUMN),

    /** Task 4: v2 adds a column while a long transaction is open. The code does not change. */
    LOCK_QUEUE("lock-queue", NAME_COLUMN, NAME_COLUMN),

    /** Task 5: v2 adds an index while writers are busy. The code does not change. */
    INDEX("index", NAME_COLUMN, NAME_COLUMN);

    private final String id;
    private final List<CustomerCode> codeOfEachRelease;

    Plan(String id, CustomerCode... codeOfEachRelease) {
        this.id = id;
        this.codeOfEachRelease = List.of(codeOfEachRelease);
    }

    public String id() {
        return id;
    }

    /** Where this plan's own migrations live, after V1. */
    public String flywayLocation() {
        return "classpath:db/" + id.replace('-', '_');
    }

    public Release release(int number) {
        if (number < 1 || number > codeOfEachRelease.size()) {
            throw new IllegalArgumentException("Plan " + id + " has releases v1 to v" + codeOfEachRelease.size() + ", not v" + number);
        }
        return new Release(this, number, codeOfEachRelease.get(number - 1));
    }

    public List<Release> releases() {
        List<Release> releases = new ArrayList<>();
        for (int number = 1; number <= codeOfEachRelease.size(); number++) {
            releases.add(release(number));
        }
        return releases;
    }

    public static Plan from(String id) {
        return Arrays.stream(values())
                .filter(plan -> plan.id.equals(id.toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown plan: " + id));
    }
}
