package com.amigoscode.batching.demo;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows what the database holds after a ./demo run: how each table gets its ids, the sequences and
 * how far they have moved, how far apart the stored ids are, and every statement Postgres executed
 * for the last request of the demo (pg_stat_statements). Run it with ./inspect (or .\inspect on
 * Windows) after ./demo.
 */
public final class Inspect {

    private static final String ID_COLUMNS = """
            select c.table_name as "table",
                   c.data_type as "type",
                   case when c.is_identity = 'YES' then 'IDENTITY: Postgres makes it while it runs the INSERT'
                        when c.column_default like 'nextval%' then 'DEFAULT ' || c.column_default
                        else 'none: the application must send it' end as "where the id comes from"
              from information_schema.columns c
             where c.table_schema = current_schema()
               and c.table_name in ('product', 'stock_level', 'price_change')
               and c.column_name = 'id'
             order by c.table_name
            """;

    private static final String SEQUENCES = """
            select sequencename as "sequence",
                   increment_by as "increment by",
                   coalesce(last_value::text, '(never used)') as "last value handed out"
              from pg_sequences
             where schemaname = current_schema()
             order by sequencename
            """;

    private static final String IDS = """
            with ids as (
                select 'product' as t, null::text as uuid, id as n from product
                union all select 'stock_level', null, id from stock_level
                union all select 'price_change', id::text, null from price_change
            ),
            steps as (
                select t, n - lag(n) over (partition by t order by n) as step from ids where n is not null
            ),
            common as (
                select t, step, count(*) as times,
                       row_number() over (partition by t order by count(*) desc, step) as rank
                  from steps where step is not null group by t, step
            )
            select tables.t as "table",
                   to_char(count(i.t), 'FM999,999,990') as "rows",
                   coalesce(min(i.n)::text, min(i.uuid), '') as "lowest id",
                   coalesce(max(i.n)::text, max(i.uuid), '') as "highest id",
                   coalesce((select string_agg('+' || c.step || ' (' || to_char(c.times, 'FM999,999,990') || 'x)', ', ' order by c.rank)
                               from common c where c.t = tables.t and c.rank <= 3), '') as "most common gaps between neighbouring ids"
              from (values ('product'), ('stock_level'), ('price_change')) as tables (t)
              left join ids i on i.t = tables.t
             group by tables.t
             order by tables.t
            """;

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            System.out.println("Usage: ./inspect     (Windows: .\\inspect)");
            System.out.println();
            System.out.println("Run it after ./demo. It reads the database only, and changes nothing.");
            return;
        }
        if (!Db.isUp()) {
            return;
        }
        try (Connection connection = Db.connect()) {
            if (!tablesExist(connection)) {
                System.out.println();
                System.out.println("The tables do not exist yet. Run ./demo first.");
                System.out.println();
                return;
            }
            System.out.println();
            System.out.println("WHERE EACH TABLE GETS ITS IDS (information_schema.columns)");
            printTable(connection, ID_COLUMNS);
            System.out.println();
            System.out.println("SEQUENCES (pg_sequences)");
            if (printTable(connection, SEQUENCES) == 0) {
                System.out.println("  none.");
            }
            System.out.println();
            System.out.println("THE ROWS AND THEIR IDS");
            printTable(connection, IDS);
            System.out.println();
            System.out.println("WHAT POSTGRES EXECUTED FOR THE LAST REQUEST OF ./demo (pg_stat_statements)");
            if (!ServerStats.available(connection)) {
                System.out.println("  pg_stat_statements is not loaded in this Postgres. The compose.yaml of this project loads it:");
                System.out.println("  docker compose down, then docker compose up -d.");
            } else {
                List<String[]> rows = new ArrayList<>();
                rows.add(new String[] {"executions", "rows", "rows each", "statement"});
                for (ServerStats.Executed statement : ServerStats.read(connection)) {
                    long each = statement.calls() == 0 ? 0 : statement.rows() / statement.calls();
                    String query = ServerStats.shorten(statement.query());
                    rows.add(new String[] {Demo.number(statement.calls()), Demo.number(statement.rows()), Demo.number(each),
                            query.length() > 90 ? query.substring(0, 87) + "..." : query});
                }
                Table.print(rows, 0, 1, 2);
            }
            System.out.println();
        }
    }

    private static boolean tablesExist(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("select to_regclass('product') is not null")) {
            result.next();
            return result.getBoolean(1);
        }
    }

    /** Prints a query result as a plain text table and returns the number of rows. */
    private static int printTable(Connection connection, String sql) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            int columns = result.getMetaData().getColumnCount();
            String[] header = new String[columns];
            for (int c = 0; c < columns; c++) {
                header[c] = result.getMetaData().getColumnLabel(c + 1);
            }
            rows.add(header);
            while (result.next()) {
                String[] row = new String[columns];
                for (int c = 0; c < columns; c++) {
                    String value = result.getString(c + 1);
                    row[c] = value == null ? "" : value;
                }
                rows.add(row);
            }
        }
        if (rows.size() > 1) {
            Table.print(rows);
        }
        return rows.size() - 1;
    }

    private Inspect() {
    }
}
