package com.amigoscode.realdb.check;

import com.amigoscode.realdb.check.probe.Recording;
import com.amigoscode.realdb.check.probe.Recording.ContextInfo;
import com.amigoscode.realdb.check.probe.StudentSuite;
import com.amigoscode.realdb.check.probe.StudentSuite.Run;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Runs your test suite once with a recorder attached and shows what it did underneath: the database
 * each test class talked to, where its schema came from, how many Postgres containers and Spring
 * contexts were started and how long each context took, and the rows left behind. Run it with
 * ./inspect (or .\inspect on Windows). Needs Docker once your tests use Testcontainers.
 */
public final class Inspect {

    public static void main(String[] args) {
        show(args);
        // The Spring contexts of your tests are still cached, with their threads: end the JVM here.
        StudentSuite.shutDown();
        System.exit(0);
    }

    private static void show(String[] args) {
        if (args.length > 0) {
            System.out.println("Usage: ./inspect        (Windows: .\\inspect)");
            System.out.println();
            System.out.println("Runs your test suite once and shows which databases, containers and Spring contexts it used.");
            return;
        }
        String startedAt = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS"));
        Run run = StudentSuite.run(StudentSuite.Variant.AS_IS);
        List<ContextInfo> contexts = Recording.contexts();

        System.out.println();
        System.out.println("TESTS (suite started at " + startedAt + ", took " + run.millis() + " ms)");
        Report.tests(run, "[PASS]", "[FAIL]");
        System.out.println("  " + run.tests().size() + " tests, " + run.passedCount() + " pass, " + run.failed().size() + " fail");

        System.out.println();
        System.out.println("DATABASE EACH TEST CLASS USED");
        Report.databases(run);

        System.out.println();
        System.out.println("WHERE EACH SCHEMA CAME FROM");
        if (contexts.isEmpty()) {
            System.out.println("  none of your tests started Spring");
        }
        for (ContextInfo context : contexts) {
            System.out.println("  context " + context.number + ": " + schema(context));
        }

        System.out.println();
        Map<String, List<ContextInfo>> servers = new LinkedHashMap<>();
        contexts.stream().filter(context -> context.database.serverId() != null)
                .forEach(context -> servers.computeIfAbsent(context.database.serverId(), id -> new ArrayList<>()).add(context));
        System.out.println("POSTGRES SERVERS (one per container): " + servers.size());
        if (!servers.isEmpty()) {
            List<String[]> rows = new ArrayList<>();
            rows.add(new String[] {"server id", "started at", "used by contexts"});
            servers.forEach((id, users) -> rows.add(new String[] {id, users.get(0).database.serverStartedAt(),
                    users.stream().map(context -> String.valueOf(context.number)).collect(Collectors.joining(", "))}));
            Report.table(rows);
        }

        System.out.println();
        System.out.println("SPRING CONTEXTS STARTED: " + contexts.size());
        if (!contexts.isEmpty()) {
            List<String[]> rows = new ArrayList<>();
            rows.add(new String[] {"#", "kind", "start-up", "used by"});
            for (ContextInfo context : contexts) {
                rows.add(new String[] {String.valueOf(context.number), context.kind,
                        String.format("%,d ms", context.loadMillis),
                        context.testClasses.stream().map(Class::getSimpleName).collect(Collectors.joining(", "))});
            }
            Report.table(rows);
        }

        System.out.println();
        System.out.println("ROWS LEFT BEHIND AFTER THE LAST TEST");
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"context", "database", "book", "subscriber"});
        for (ContextInfo context : contexts) {
            rows.add(leftBehind(context));
        }
        if (rows.size() > 1) {
            Report.table(rows);
        } else {
            System.out.println("  no database");
        }
        System.out.println();
    }

    private static String schema(ContextInfo context) {
        if (!context.isActive()) {
            return "unknown: the context was closed (@DirtiesContext), its database with it";
        }
        DataSource dataSource = context.dataSource();
        if (dataSource == null) {
            return "no DataSource";
        }
        if (!context.database.flywaySchema()) {
            return "made up by Hibernate from the entities (no flyway_schema_history table)";
        }
        List<String> applied = new JdbcTemplate(dataSource).queryForList(
                "select 'V' || version || ' ' || description from flyway_schema_history where success order by installed_rank",
                String.class);
        return "Flyway migrations " + String.join(", ", applied);
    }

    private static String[] leftBehind(ContextInfo context) {
        String database = Report.product(context.database);
        if (!context.isActive()) {
            return new String[] {String.valueOf(context.number), database, "gone", "(context closed)"};
        }
        JdbcTemplate jdbc = new JdbcTemplate(context.dataSource());
        return new String[] {String.valueOf(context.number), database, count(jdbc, "book"), count(jdbc, "subscriber")};
    }

    private static String count(JdbcTemplate jdbc, String table) {
        try {
            return String.valueOf(jdbc.queryForObject("select count(*) from " + table, Long.class));
        } catch (RuntimeException e) {
            return "no table";
        }
    }

    private Inspect() {
    }
}
