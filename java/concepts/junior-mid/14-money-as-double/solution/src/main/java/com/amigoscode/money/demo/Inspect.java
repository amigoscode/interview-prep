package com.amigoscode.money.demo;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Shows how the money really sits in the database: the column types, the stored values exactly as
 * Postgres holds them, the day's total worked out by Postgres and by the application, and the same
 * values in four column types side by side. Run ./demo first, then ./inspect (or .\inspect).
 */
public final class Inspect {

    private static final int ROWS_SHOWN = 5;

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            System.out.println("Usage: ./inspect     (Windows: .\\inspect)");
            System.out.println();
            System.out.println("Run ./demo first (any scenario), then ./inspect to see what it left in the database.");
            return;
        }
        if (!Db.isUp()) {
            return;
        }
        try (Connection connection = Db.connect()) {
            if (!tableExists(connection)) {
                System.out.println();
                System.out.println("There is no payment table yet. Run ./demo first.");
                return;
            }
            columns(connection);
            storedValues(connection);
            appTotal(postgresTotal(connection));
            fourColumnTypes(connection);
        }
        System.out.println();
    }

    private static boolean tableExists(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("select to_regclass('payment') is not null")) {
            result.next();
            return result.getBoolean(1);
        }
    }

    private static void columns(Connection connection) throws SQLException {
        System.out.println();
        System.out.println("COLUMNS OF THE payment TABLE (information_schema.columns)");
        Table.print(connection, """
                select column_name, data_type, coalesce(numeric_precision::text, '') as numeric_precision,
                       coalesce(numeric_scale::text, '') as numeric_scale
                  from information_schema.columns
                 where table_name = 'payment' and column_name in ('amount', 'refunded')
                 order by ordinal_position
                """);
    }

    private static void storedValues(Connection connection) throws SQLException {
        long rows = Table.count(connection, "select count(*) from payment");
        System.out.println();
        System.out.println("PAYMENTS AS POSTGRES STORES THEM (the first " + Math.min(rows, ROWS_SHOWN) + " of " + rows + ")");
        if (rows == 0) {
            System.out.println("  none. Run ./demo first.");
            return;
        }
        List<String[]> table = new ArrayList<>();
        table.add(new String[] {"id", "status", "amount", "exact value of amount", "refunded", "exact value of refunded"});
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(
                     "select id, status, amount, amount::text, refunded, refunded::text from payment order by id limit " + ROWS_SHOWN)) {
            while (result.next()) {
                table.add(new String[] {result.getString(1), result.getString(2),
                        result.getString(4), exact(result.getObject(3)),
                        result.getString(6), exact(result.getObject(5))});
            }
        }
        Table.print(table);
        System.out.println("  \"amount\" is what Postgres prints. \"exact value\" is the number the column really holds:");
        System.out.println("  read with getDouble() and printed with new BigDecimal(double), or read as a BigDecimal.");
    }

    /** The exact number behind a value read from the database. */
    private static String exact(Object value) {
        return switch (value) {
            case null -> "";
            case Float f -> new BigDecimal(f.doubleValue()).toPlainString();
            case Double d -> new BigDecimal(d).toPlainString();
            case BigDecimal b -> b.toPlainString();
            default -> value.toString();
        };
    }

    /** Prints Postgres's sum for the day of the first payment and returns that day, or null. */
    private static String postgresTotal(Connection connection) throws SQLException {
        String day;
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("select captured_on::text from payment order by id limit 1")) {
            day = result.next() ? result.getString(1) : null;
        }
        if (day == null) {
            return null;
        }
        System.out.println();
        System.out.println("THE DAY'S TOTAL, TWICE (every payment captured on " + day + ")");
        try (PreparedStatement statement = connection.prepareStatement(
                "select count(*), sum(amount)::text from payment where captured_on = ?::date")) {
            statement.setString(1, day);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                long rows = result.getLong(1);
                System.out.println("  Postgres, select sum(amount) over " + rows + (rows == 1 ? " row:   " : " rows:  ")
                        + result.getString(2));
            }
        }
        return day;
    }

    private static void appTotal(String day) {
        if (day == null) {
            return;
        }
        // The real application, started just for this: it must not run schema.sql (that would empty the table).
        try (ConfigurableApplicationContext context = App.start(List.of("--spring.sql.init.mode=never"))) {
            Http.Response response = new Http(App.baseUrl(context)).get("/api/payments/daily-total?date=" + day);
            System.out.println("  The app, GET /api/payments/daily-total:  " + response.status() + " "
                    + Http.shorten(response.body(), 140));
        } catch (Exception e) {
            System.out.println("  The app did not start: " + App.why(e));
        }
    }

    private static void fourColumnTypes(Connection connection) throws SQLException {
        System.out.println();
        System.out.println("THE SAME 1,000 PAYMENTS OF 0.10 IN FOUR COLUMN TYPES (a temporary table, gone when ./inspect ends)");
        try (Statement statement = connection.createStatement()) {
            statement.execute("""
                    create temporary table side_by_side (
                        as_real    real,
                        as_double  double precision,
                        as_numeric numeric(19,2),
                        as_any     numeric
                    )""");
            statement.execute("""
                    insert into side_by_side
                    select 0.10, 0.10, 0.10, 0.10 from generate_series(1, 1000)""");
            List<String[]> table = new ArrayList<>();
            table.add(new String[] {"column type", "0.10 is stored as", "sum() of the 1,000 rows"});
            row(statement, table, "real", "as_real");
            row(statement, table, "double precision", "as_double");
            row(statement, table, "numeric(19,2)", "as_numeric");
            row(statement, table, "numeric", "as_any");
            Table.print(table);

            System.out.println();
            System.out.println("WHAT numeric(19,2) DOES WITH MORE THAN 2 DECIMALS (no error, no warning)");
            List<String[]> rounding = new ArrayList<>();
            rounding.add(new String[] {"inserted", "stored"});
            for (String value : List.of("0.105", "0.115", "0.30000000000000004", "-0.105")) {
                try (ResultSet result = statement.executeQuery(
                        "insert into side_by_side (as_numeric) values (" + value + ") returning as_numeric::text")) {
                    result.next();
                    rounding.add(new String[] {value, result.getString(1)});
                }
            }
            Table.print(rounding);
            statement.execute("drop table side_by_side");
        }
    }

    private static void row(Statement statement, List<String[]> table, String type, String column) throws SQLException {
        try (ResultSet result = statement.executeQuery(
                "select (select " + column + " from side_by_side limit 1), sum(" + column + ")::text from side_by_side")) {
            result.next();
            table.add(new String[] {type, exact(result.getObject(1)), result.getString(2)});
        }
    }

    /** Prints rows as a plain text table. */
    private static final class Table {

        static long count(Connection connection, String sql) throws SQLException {
            try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
                result.next();
                return result.getLong(1);
            }
        }

        static void print(Connection connection, String sql) throws SQLException {
            List<String[]> rows = new ArrayList<>();
            try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
                int columns = result.getMetaData().getColumnCount();
                String[] header = new String[columns];
                for (int c = 0; c < columns; c++) {
                    header[c] = result.getMetaData().getColumnLabel(c + 1).toLowerCase(Locale.ROOT);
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
            print(rows);
        }

        static void print(List<String[]> rows) {
            int[] widths = new int[rows.get(0).length];
            for (String[] row : rows) {
                for (int c = 0; c < row.length; c++) {
                    widths[c] = Math.max(widths[c], row[c].length());
                }
            }
            for (int r = 0; r < rows.size(); r++) {
                StringBuilder line = new StringBuilder("  ");
                for (int c = 0; c < widths.length; c++) {
                    line.append(String.format("%-" + widths[c] + "s", rows.get(r)[c])).append("  ");
                }
                System.out.println(line.toString().stripTrailing());
                if (r == 0) {
                    StringBuilder rule = new StringBuilder("  ");
                    for (int width : widths) {
                        rule.append("-".repeat(width)).append("  ");
                    }
                    System.out.println(rule.toString().stripTrailing());
                }
            }
        }
    }

    private Inspect() {
    }
}
