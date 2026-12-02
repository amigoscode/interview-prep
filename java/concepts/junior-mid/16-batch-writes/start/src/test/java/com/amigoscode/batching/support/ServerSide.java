package com.amigoscode.batching.support;

import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;

/** What Postgres itself executed, read from pg_stat_statements. */
public final class ServerSide {

    /** One statement as Postgres normalised it, how many times it ran, and how many rows it touched. */
    public record Statement(String query, long executions, long rows) {
    }

    public record Executed(List<Statement> statements) {

        /** How many times Postgres ran a statement that starts with the prefix, for example "insert into product". */
        public long executions(String prefix) {
            return matching(prefix).stream().mapToLong(Statement::executions).sum();
        }

        public long rows(String prefix) {
            return matching(prefix).stream().mapToLong(Statement::rows).sum();
        }

        private List<Statement> matching(String prefix) {
            return statements.stream()
                    .filter(statement -> statement.query().toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT)))
                    .toList();
        }

        public String describe() {
            StringBuilder text = new StringBuilder("Postgres executed:");
            statements.forEach(statement -> text.append(String.format("%n%,d x %s", statement.executions(),
                    statement.query().length() > 90 ? statement.query().substring(0, 90) + "..." : statement.query())));
            return text.toString();
        }
    }

    static Executed during(JdbcTemplate jdbc, Runnable work) {
        jdbc.execute("select pg_stat_statements_reset()");
        work.run();
        return new Executed(jdbc.query("""
                select regexp_replace(query, '\\s+', ' ', 'g') as query, calls, rows
                  from pg_stat_statements
                 where dbid = (select oid from pg_database where datname = current_database())
                   and query !~* 'pg_stat_statements'
                 order by calls desc
                """, (row, number) -> new Statement(row.getString(1), row.getLong(2), row.getLong(3))));
    }

    private ServerSide() {
    }
}
