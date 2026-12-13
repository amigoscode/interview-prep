package com.amigoscode.migrations.demo;

import com.amigoscode.migrations.deploy.Db;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * What the database looks like right now: the Flyway history, the columns of customer, its indexes,
 * every session that is inside a transaction or waiting, and the locks they hold or wait for. Run it with
 * ./inspect (or .\inspect on Windows), on its own or in a second terminal while ./demo --pause runs.
 */
public final class Inspect {

    static final String HISTORY = """
            select installed_rank as rank, version, description, type, success
              from flyway_schema_history
             order by installed_rank
            """;

    // pg_attribute, not information_schema.columns: that view calls pg_get_expr() for the defaults, which
    // waits for a lock on the table, and so would ./inspect, at exactly the moment you want to look.
    static final String COLUMNS = """
            select a.attname as column_name,
                   format_type(a.atttypid, a.atttypmod) as type,
                   case when a.attnotnull then 'NOT NULL' else 'null' end as nulls,
                   case when a.atthasdef then 'yes' else '' end as has_default
              from pg_attribute a
             where a.attrelid = to_regclass('public.customer')
               and a.attnum > 0
               and not a.attisdropped
             order by a.attnum
            """;

    // Catalogue columns only, for the same reason: pg_get_indexdef() would wait too.
    static final String INDEXES = """
            select c.relname as index,
                   i.indisvalid as valid,
                   i.indisready as ready,
                   i.indisunique as unique,
                   (select string_agg(a.attname, ', ') from pg_attribute a
                     where a.attrelid = i.indrelid and a.attnum = any(i.indkey)) as columns
              from pg_index i
              join pg_class c on c.oid = i.indexrelid
             where i.indrelid = to_regclass('public.customer')
             order by c.relname
            """;

    static final String SESSIONS = """
            select a.pid,
                   a.application_name as who,
                   a.state,
                   coalesce(a.wait_event_type || ': ' || a.wait_event, '') as waiting_on,
                   case when cardinality(pg_blocking_pids(a.pid)) = 0 then ''
                        else array_to_string(pg_blocking_pids(a.pid), ', ') end as blocked_by_pid,
                   left(btrim(regexp_replace(regexp_replace(a.query, '--[^\\n]*', '', 'g'), '\\s+', ' ', 'g')), 60) as last_statement
              from pg_stat_activity a
             where a.datname = current_database()
               and a.pid <> pg_backend_pid()
               and a.backend_type = 'client backend'
               and (a.state <> 'idle' or a.xact_start is not null)
             order by a.backend_start, a.pid
            """;

    /** Table locks on our tables, plus every lock someone is waiting for (virtualxid, transactionid...). */
    static final String LOCKS = """
            select l.pid,
                   a.application_name as who,
                   coalesce(c.relname, l.locktype) as locked_object,
                   l.mode,
                   case when l.granted then 'held' else 'WAITING' end as status
              from pg_locks l
              join pg_stat_activity a on a.pid = l.pid
              left join pg_class c on c.oid = l.relation
             where a.datname = current_database()
               and l.pid <> pg_backend_pid()
               and ((c.relnamespace = 'public'::regnamespace and c.relkind = 'r') or not l.granted)
             order by a.backend_start, l.pid, l.granted desc, locked_object
            """;

    public static void main(String[] args) throws Exception {
        boolean watch = false;
        for (String arg : args) {
            if (arg.equals("--watch")) {
                watch = true;
            } else {
                System.out.println("Usage: ./inspect [--watch]     (Windows: .\\inspect [--watch])");
                System.out.println();
                System.out.println("  --watch   refresh every second for one minute (Ctrl+C to stop)");
                return;
            }
        }
        Db db = Db.fromEnvironment();
        if (!Demo.isUp(db)) {
            return;
        }
        int rounds = watch ? 60 : 1;
        for (int round = 0; round < rounds; round++) {
            // A new connection each time: ./demo ends old sessions when it starts, but never this one.
            try (Connection connection = db.connect("inspect")) {
                snapshot(connection);
            }
            if (round < rounds - 1) {
                Thread.sleep(1000);
            }
        }
    }

    private static void snapshot(Connection connection) throws SQLException {
        System.out.println();
        System.out.println("==== " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS")) + " ====");
        System.out.println();
        System.out.println("FLYWAY HISTORY (flyway_schema_history)");
        if (exists(connection, "flyway_schema_history")) {
            if (Table.print(connection, HISTORY) == 0) {
                System.out.println("  empty");
            }
        } else {
            System.out.println("  no history table. Run ./demo first.");
        }
        System.out.println();
        System.out.println("COLUMNS OF customer");
        if (Table.print(connection, COLUMNS) == 0) {
            System.out.println("  there is no customer table");
        }
        System.out.println();
        System.out.println("INDEXES ON customer (valid = f: the planner ignores it. ready = t: every write still updates it)");
        Table.print(connection, INDEXES);
        System.out.println();
        System.out.println("SESSIONS IN A TRANSACTION OR WAITING (blocked_by_pid comes from pg_blocking_pids)");
        if (Table.print(connection, SESSIONS) == 0) {
            System.out.println("  none. Run ./demo --scenario lock-queue --pause in another terminal to see some.");
        }
        System.out.println();
        System.out.println("LOCKS: table locks held, and every lock being waited for");
        if (Table.print(connection, LOCKS) == 0) {
            System.out.println("  none");
        }
    }

    private static boolean exists(Connection connection, String table) throws SQLException {
        try (var statement = connection.prepareStatement("select to_regclass(?) is not null")) {
            statement.setString(1, "public." + table);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getBoolean(1);
            }
        }
    }

    private Inspect() {
    }
}
