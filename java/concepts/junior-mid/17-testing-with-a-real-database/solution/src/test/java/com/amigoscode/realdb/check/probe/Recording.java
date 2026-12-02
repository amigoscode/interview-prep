package com.amigoscode.realdb.check.probe;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * What the probe saw while your test suite ran: every Spring context it started, how long that took,
 * and which database each one was connected to. Filled by {@link SuiteProbe} during the first run of
 * your suite in this JVM, read by the checks and by ./inspect.
 */
public final class Recording {

    /** One Spring application context that your tests used. */
    public static final class ContextInfo {

        public final int number;
        public final String kind;
        public final long loadMillis;
        public final DatabaseInfo database;
        public final List<Class<?>> testClasses = new ArrayList<>();
        final ApplicationContext context;

        ContextInfo(int number, String kind, long loadMillis, DatabaseInfo database, ApplicationContext context) {
            this.number = number;
            this.kind = kind;
            this.loadMillis = loadMillis;
            this.database = database;
            this.context = context;
        }

        public boolean isActive() {
            return !(context instanceof ConfigurableApplicationContext configurable) || configurable.isActive();
        }

        public DataSource dataSource() {
            return context.getBeanProvider(DataSource.class).getIfUnique();
        }
    }

    /**
     * The database behind a context's DataSource. {@code serverId} is Postgres's system identifier: every
     * Postgres server (every container) has a different one.
     */
    public record DatabaseInfo(String product, String version, String url, String serverId, String serverStartedAt,
                               boolean flywaySchema) {

        static final DatabaseInfo NONE = new DatabaseInfo("none", "", "", null, null, false);

        public boolean isPostgres() {
            return product.equalsIgnoreCase("PostgreSQL");
        }

        public boolean isH2() {
            return product.equalsIgnoreCase("H2");
        }

        public String describe() {
            if (this == NONE) {
                return "no DataSource";
            }
            String name = isPostgres() ? "PostgreSQL " + version.split(" ")[0] : product + " " + version.split(" ")[0];
            return name + "  " + url;
        }
    }

    private static volatile boolean active;
    private static final Map<ApplicationContext, ContextInfo> CONTEXTS = new IdentityHashMap<>();
    private static final Map<Class<?>, ContextInfo> CLASSES = new LinkedHashMap<>();
    private static final Map<ApplicationContext, DatabaseInfo> DESCRIBED = new IdentityHashMap<>();

    private Recording() {
    }

    static boolean isActive() {
        return active;
    }

    static synchronized void start() {
        CONTEXTS.clear();
        CLASSES.clear();
        active = true;
    }

    static synchronized void stop() {
        active = false;
    }

    /** Called for every test instance. The first time a context is seen, the call to getApplicationContext loads it. */
    static synchronized ContextInfo seen(Class<?> testClass, String kind, ApplicationContext context, long loadMillis) {
        ContextInfo info = CONTEXTS.get(context);
        if (info == null) {
            info = new ContextInfo(CONTEXTS.size() + 1, kind, loadMillis, describeOnce(context), context);
            CONTEXTS.put(context, info);
        }
        if (!CLASSES.containsKey(testClass)) {
            CLASSES.put(testClass, info);
            info.testClasses.add(testClass);
        }
        return info;
    }

    /** Closes every context your tests used, in any run, so nothing is left to close at JVM exit. */
    static synchronized void closeAll() {
        for (ApplicationContext context : DESCRIBED.keySet()) {
            if (context instanceof ConfigurableApplicationContext configurable && configurable.isActive()) {
                try {
                    configurable.close();
                } catch (RuntimeException e) {
                    // Closing is tidying up: nothing to report.
                }
            }
        }
    }

    /** The database behind a context, looked up once per context. */
    static synchronized DatabaseInfo describeOnce(ApplicationContext context) {
        return DESCRIBED.computeIfAbsent(context, Recording::describe);
    }

    /** Every context your suite started, in the order they were started. */
    public static synchronized List<ContextInfo> contexts() {
        List<ContextInfo> all = new ArrayList<>(CONTEXTS.values());
        all.sort((a, b) -> Integer.compare(a.number, b.number));
        return all;
    }

    /** Which context each Spring test class used. Test classes without Spring are not in here. */
    public static synchronized Map<Class<?>, ContextInfo> classes() {
        return new LinkedHashMap<>(CLASSES);
    }

    private static DatabaseInfo describe(ApplicationContext context) {
        DataSource dataSource = context.getBeanProvider(DataSource.class).getIfUnique();
        if (dataSource == null) {
            return DatabaseInfo.NONE;
        }
        try (Connection connection = dataSource.getConnection()) {
            var meta = connection.getMetaData();
            String product = meta.getDatabaseProductName();
            String serverId = null;
            String startedAt = null;
            if (product.equalsIgnoreCase("PostgreSQL")) {
                try (Statement statement = connection.createStatement();
                     ResultSet rows = statement.executeQuery("""
                             select system_identifier::text,
                                    to_char(pg_postmaster_start_time(), 'HH24:MI:SS.MS')
                               from pg_control_system()""")) {
                    rows.next();
                    serverId = rows.getString(1);
                    startedAt = rows.getString(2);
                }
            }
            boolean flyway;
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(
                         "select count(*) from information_schema.tables where lower(table_name) = 'flyway_schema_history'")) {
                rows.next();
                flyway = rows.getInt(1) > 0;
            }
            return new DatabaseInfo(product, meta.getDatabaseProductVersion(), meta.getURL(), serverId, startedAt, flyway);
        } catch (Exception e) {
            return new DatabaseInfo("unknown (" + e.getClass().getSimpleName() + ")", "", "", null, null, false);
        }
    }
}
