package com.amigoscode.migrations.deploy;

import com.amigoscode.migrations.release.Plan;
import com.amigoscode.migrations.release.Release;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * A rolling deploy of every release in a plan, one after the other, against one database.
 *
 * <p>Each deploy: the new version starts and runs its migration while the old version keeps serving.
 * Then comes the deploy window, when both versions are up and the load balancer sends requests to each in
 * turn. Then the old version is stopped. The requests are sent one at a time, in a fixed order, so every
 * run gives the same counts.
 *
 * <p>A request counts as an error when the status is wrong, or when a read returns a different name from
 * the one that was written: a version that reads an empty column fails silently, with a 200.
 */
public final class Rollout {

    /** The customers v1 creates before the deploy. Every version reads them during every window. */
    static final Map<String, String> SEED = Map.of(
            "Ada Lovelace", "ada@example.com",
            "Alan Turing", "alan@example.com",
            "Grace Hopper", "grace@example.com");

    public record Tally(String version, int requests, int errors, List<String> firstErrors) {
    }

    public record Deploy(int number, String from, String to, List<String> migrations, Tally old, Tally fresh, String failure) {

        public boolean ok() {
            return failure == null && old.errors() == 0 && fresh.errors() == 0;
        }

        /** One line that says what went wrong, for an assertion message. */
        public String problem() {
            if (failure != null) {
                return failure;
            }
            List<String> errors = new ArrayList<>(old.firstErrors());
            errors.addAll(fresh.firstErrors());
            return old.version() + " " + old.errors() + " errors, " + fresh.version() + " " + fresh.errors()
                    + " errors" + (errors.isEmpty() ? "" : ". First: " + errors.getFirst());
        }
    }

    public record Report(Plan plan, int deploysPlanned, List<Deploy> deploys, String failure) {

        public Optional<Deploy> deploy(int number) {
            return deploys.stream().filter(deploy -> deploy.number() == number).findFirst();
        }

        public boolean ok() {
            return failure == null && deploys.size() == deploysPlanned && deploys.stream().allMatch(Deploy::ok);
        }
    }

    private Rollout() {
    }

    /**
     * Starts v1 on an empty database, loads customers, then deploys v2, v3, ... in turn.
     * Never throws: what went wrong is in the report.
     */
    public static Report run(Plan plan, Db db, int requestsPerVersion, int extraRows, Consumer<String> out) {
        List<Release> releases = plan.releases();
        int deploysPlanned = releases.size() - 1;
        List<Deploy> deploys = new ArrayList<>();
        Pod old;

        out.accept("Before the deploy");
        List<String> known = new ArrayList<>();
        try {
            old = Pod.start(releases.getFirst(), db);
        } catch (RuntimeException e) {
            return new Report(plan, deploysPlanned, deploys, "v1 did not start: " + rootMessage(e));
        }
        Map<Long, String> seeded = new LinkedHashMap<>();
        try {
            known.addAll(appliedMigrations(db));
            out.accept("  v1 starts. Flyway applies " + String.join(", ", known) + ". v1 " + releases.getFirst().code().description() + ".");
            for (Map.Entry<String, String> customer : new java.util.TreeMap<>(SEED).entrySet()) {
                Pod.Response created = old.create(customer.getKey(), customer.getValue());
                if (created.status() != 201) {
                    old.close();
                    return new Report(plan, deploysPlanned, deploys, "v1 could not create a customer: " + created);
                }
                seeded.put(created.id(), customer.getKey());
            }
            loadMoreCustomers(db, extraRows);
            out.accept("  v1 serves. " + seeded.size() + " customers created over HTTP, " + extraRows + " more loaded with SQL.");
        } catch (SQLException e) {
            old.close();
            return new Report(plan, deploysPlanned, deploys, "could not load customers: " + rootMessage(e));
        }

        for (int i = 1; i < releases.size(); i++) {
            Release next = releases.get(i);
            out.accept("");
            out.accept("Deploy " + i + " of " + deploysPlanned + ": " + old.label() + " -> " + next.label());
            Pod fresh;
            try {
                fresh = Pod.start(next, db);
            } catch (RuntimeException e) {
                String failure = next.label() + " did not start: " + rootMessage(e);
                out.accept("  " + failure);
                old.close();
                deploys.add(new Deploy(i, old.label(), next.label(), List.of(), empty(old.label()), empty(next.label()), failure));
                return new Report(plan, deploysPlanned, deploys, null);
            }
            List<String> migrations;
            try {
                migrations = appliedMigrations(db);
            } catch (SQLException e) {
                migrations = List.of();
            }
            List<String> applied = new ArrayList<>(migrations);
            applied.removeAll(known);
            known.clear();
            known.addAll(migrations);
            out.accept("  " + next.label() + " starts. Flyway applies " + (applied.isEmpty() ? "nothing" : String.join(", ", applied))
                    + ". " + next.label() + " " + next.code().description() + ".");
            out.accept("  Deploy window: " + old.label() + " and " + next.label() + " both serve. The load balancer sends "
                    + requestsPerVersion + " requests to each, in turn:");
            Tally[] tallies = window(old, fresh, requestsPerVersion, seeded, out);
            out.accept("    " + summary(tallies[0]));
            out.accept("    " + summary(tallies[1]));
            old.close();
            out.accept("  " + old.label() + " stopped. Every instance now runs " + next.label() + ".");
            deploys.add(new Deploy(i, old.label(), next.label(), applied, tallies[0], tallies[1], null));
            old = fresh;
        }
        old.close();
        return new Report(plan, deploysPlanned, deploys, null);
    }

    private static Tally[] window(Pod old, Pod fresh, int requests, Map<Long, String> seeded, Consumer<String> out) {
        Map<Long, String> written = new LinkedHashMap<>();
        List<Long> createdByOld = new ArrayList<>();
        List<Long> createdByFresh = new ArrayList<>();
        List<String> oldErrors = new ArrayList<>();
        List<String> freshErrors = new ArrayList<>();
        int[] errorCount = new int[2];
        List<Long> seededIds = new ArrayList<>(seeded.keySet());
        int shown = 0;

        for (int i = 0; i < requests; i++) {
            for (int side = 0; side < 2; side++) {
                Pod pod = side == 0 ? old : fresh;
                List<Long> mine = side == 0 ? createdByOld : createdByFresh;
                List<Long> theirs = side == 0 ? createdByFresh : createdByOld;
                String line;
                String error;
                switch (i % 3) {
                    case 0 -> {
                        String name = pod.label() + " customer " + (i / 3 + 1);
                        Pod.Response response = pod.create(name, pod.label() + "." + (i / 3 + 1) + "@example.com");
                        if (response.status() == 201 && response.id() != null) {
                            mine.add(response.id());
                            written.put(response.id(), name);
                            line = "POST /customers";
                            error = null;
                        } else {
                            line = "POST /customers";
                            error = describeFailure(response);
                        }
                        line = String.format("%-22s -> %s", line, error == null ? "201 id " + response.id() : error);
                    }
                    default -> {
                        long id;
                        String expected;
                        if (i % 3 == 1 && !theirs.isEmpty()) {
                            id = theirs.getLast();
                            expected = written.get(id);
                        } else {
                            id = seededIds.get((i / 3) % seededIds.size());
                            expected = seeded.get(id);
                        }
                        Pod.Response response = pod.get(id);
                        if (response.status() != 200) {
                            error = describeFailure(response);
                        } else if (!Objects.equals(expected, response.name())) {
                            error = "200 but the name is " + (response.name() == null ? "null" : "\"" + response.name() + "\"")
                                    + ", expected \"" + expected + "\"";
                        } else {
                            error = null;
                        }
                        line = String.format("%-22s -> %s", "GET  /customers/" + id, error == null ? "200 \"" + response.name() + "\"" : error);
                    }
                }
                if (error != null) {
                    errorCount[side]++;
                    List<String> errors = side == 0 ? oldErrors : freshErrors;
                    if (errors.size() < 3) {
                        errors.add(pod.label() + " " + line.replaceAll("\\s+->", " ->"));
                    }
                }
                if (shown < 6) {
                    out.accept("    " + pod.label() + "  " + line);
                    shown++;
                    if (shown == 6) {
                        out.accept("    ...");
                    }
                }
            }
        }
        return new Tally[] {
                new Tally(old.label(), requests, errorCount[0], oldErrors),
                new Tally(fresh.label(), requests, errorCount[1], freshErrors)};
    }

    private static String summary(Tally tally) {
        return tally.version() + ": " + tally.requests() + " requests, " + tally.errors() + " failed";
    }

    private static String describeFailure(Pod.Response response) {
        if (response.status() == 0) {
            return "no answer (" + response.error() + ")";
        }
        return response.status() + (response.error() == null ? "" : " " + response.error());
    }

    private static Tally empty(String version) {
        return new Tally(version, 0, 0, List.of());
    }

    /** Production has more customers than the three above: the backfill has real work to do. */
    private static void loadMoreCustomers(Db db, int rows) throws SQLException {
        try (Connection connection = db.connect("load");
             PreparedStatement insert = connection.prepareStatement("""
                     insert into customer (name, email)
                     select 'Customer ' || g, 'customer' || g || '@example.com' from generate_series(1, ?) g
                     """)) {
            insert.setInt(1, rows);
            insert.executeUpdate();
        }
    }

    /** "V1 create customer", "V2 add full name", ... in the order Flyway applied them. */
    public static List<String> appliedMigrations(Db db) throws SQLException {
        List<String> migrations = new ArrayList<>();
        try (Connection connection = db.connect("history");
             PreparedStatement query = connection.prepareStatement(
                     "select version, description from flyway_schema_history where success order by installed_rank");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) {
                migrations.add("V" + rows.getString(1) + " " + rows.getString(2).toLowerCase(java.util.Locale.ROOT));
            }
        }
        return migrations;
    }

    /** The innermost message, first line only: usually the database's own words. */
    public static String rootMessage(Throwable failure) {
        Throwable root = failure;
        String message = failure.getMessage();
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
            if (root.getMessage() != null) {
                message = root.getMessage();
            }
        }
        if (message == null) {
            return root.getClass().getSimpleName();
        }
        return message.strip().lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("---"))
                .findFirst().orElse(root.getClass().getSimpleName());
    }
}
