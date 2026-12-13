package com.amigoscode.scheduling.demo;

import com.amigoscode.scheduling.deploy.Db;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Looks inside the database: who holds the job's lock (the shedlock table and the advisory locks in
 * pg_locks), how many reminders each customer got, and the work queue. Run it after a demo, or in a second
 * terminal while ./demo --pause waits. ./inspect --watch refreshes every second, ./inspect --all lists
 * every customer.
 */
public final class Inspect {

    public static void main(String[] args) throws Exception {
        boolean watch = false;
        boolean all = false;
        for (String arg : args) {
            switch (arg) {
                case "--watch" -> watch = true;
                case "--all" -> all = true;
                default -> {
                    System.out.println("Usage: ./inspect [--watch] [--all]");
                    System.out.println("  --watch  refresh every second (Ctrl+C to stop)");
                    System.out.println("  --all    list every customer, not just the first 10");
                    return;
                }
            }
        }
        Db db = Db.fromEnvironment();
        if (!db.isUp()) {
            return;
        }
        try (Connection connection = db.connect("inspect")) {
            try (Statement statement = connection.createStatement()) {
                // Times below are London time, the zone the business and the demo talk in.
                statement.execute("set time zone 'Europe/London'");
            }
            do {
                if (watch) {
                    System.out.print("\033[H\033[2J");
                    System.out.flush();
                }
                print(connection, all);
                if (watch) {
                    Thread.sleep(1000);
                }
            } while (watch);
        }
    }

    private static void print(Connection connection, boolean all) throws SQLException {
        if (!exists(connection, "invoice")) {
            System.out.println();
            System.out.println("No tables yet. Run ./demo first.");
            System.out.println();
            return;
        }

        System.out.println();
        System.out.println("SHEDLOCK (one row per lock name; times are London time)");
        if (!exists(connection, "shedlock")) {
            System.out.println("  (there is no shedlock table: Task 2 adds it to schema.sql)");
        } else if (Table.print(connection, """
                select name, locked_by,
                       to_char(locked_at, 'Dy DD Mon HH24:MI:SS') as locked_at,
                       to_char(lock_until, 'Dy DD Mon HH24:MI:SS') as lock_until
                  from shedlock order by name
                """) == 0) {
            System.out.println("  (empty: no instance has taken a ShedLock lock yet)");
        }

        System.out.println();
        System.out.println("ADVISORY LOCKS IN pg_locks (key 7001 is the reminder job; holder = the instance the connection belongs to)");
        if (Table.print(connection, """
                select l.pid,
                       a.application_name as holder,
                       (l.classid::bigint << 32) | l.objid::bigint as key,
                       l.granted,
                       a.state as session_state,
                       coalesce(extract(epoch from now() - a.xact_start)::int || ' s', '') as in_transaction_for,
                       left(a.query, 45) as last_statement
                  from pg_locks l
                  join pg_stat_activity a on a.pid = l.pid
                 where l.locktype = 'advisory'
                 order by l.pid
                """) == 0) {
            System.out.println("  (none)");
        }

        System.out.println();
        System.out.println("CONNECTIONS BY INSTANCE (each instance has its own pool of up to 3)");
        if (Table.print(connection, """
                select application_name as instance, coalesce(state, '') as state, count(*) as connections
                  from pg_stat_activity
                 where datname = current_database() and application_name like 'instance-%'
                 group by application_name, state
                 order by application_name, state
                """) == 0) {
            System.out.println("  (no instance is running)");
        }

        System.out.println();
        System.out.println("INVOICES AND REMINDERS");
        Table.print(connection, """
                select (select count(*) from invoice) as invoices,
                       (select count(*) from invoice where paid_at is null) as unpaid,
                       (select count(*) from invoice where reminder_sent_at is not null) as marked_reminded,
                       (select count(*) from email_outbox) as reminders_sent,
                       (select count(*) from (select 1 from email_outbox group by invoice_id having count(*) > 1) d)
                           as invoices_reminded_twice_or_more
                """);

        System.out.println();
        System.out.println("REMINDERS PER CUSTOMER (most reminders first" + (all ? ")" : ", first 10; ./inspect --all for every customer)"));
        Table.print(connection, """
                select c.id as customer,
                       c.email,
                       count(distinct i.id) as invoices,
                       count(o.id) as reminders,
                       coalesce(string_agg(o.sent_by, ',' order by o.sent_by), '') as sent_by,
                       case when count(o.id) > count(distinct i.id) then 'DUPLICATE'
                            when count(o.id) = 0 then 'none yet'
                            else '' end as flag
                  from customer c
                  join invoice i on i.customer_id = c.id
                  left join email_outbox o on o.invoice_id = i.id
                 group by c.id, c.email
                 order by count(o.id) desc, c.id
                """ + (all ? "" : " limit 10"));

        System.out.println();
        System.out.println("REMINDERS BY SENDER");
        if (Table.print(connection, """
                select sent_by, count(*) as reminders
                  from email_outbox group by sent_by order by sent_by
                """) == 0) {
            System.out.println("  (none sent)");
        }

        System.out.println();
        System.out.println("QUEUE: reminder_task BY STATE AND claimed_by (Task 5)");
        if (Table.print(connection, """
                select state, coalesce(claimed_by, '') as claimed_by, count(*) as tasks,
                       max(attempts) as max_attempts,
                       coalesce(to_char(max(claimed_at), 'Dy HH24:MI:SS'), '') as last_claimed_at
                  from reminder_task group by state, claimed_by order by state, claimed_by
                """) == 0) {
            System.out.println("  (empty: only --scenario queue and queue-crash use the queue)");
        }
        System.out.println();
    }

    private static boolean exists(Connection connection, String table) throws SQLException {
        try (Statement statement = connection.createStatement();
             var result = statement.executeQuery("select to_regclass('public." + table + "') is not null")) {
            result.next();
            return result.getBoolean(1);
        }
    }

    private Inspect() {
    }
}
