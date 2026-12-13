package com.amigoscode.migrations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.migrations.deploy.Probe;
import com.amigoscode.migrations.support.PostgresTest;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 5, the facts. These pass from the start: they pin down what Postgres 17 does with index builds. */
@Tag("task5")
class IndexIT extends PostgresTest {

    private static final Duration SAFETY_NET = Duration.ofSeconds(30);

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @BeforeEach
    void customers() throws Exception {
        resetDatabase();
        execute("create table customer (id bigserial primary key, name text not null, email text not null)");
        execute("insert into customer (name, email) select 'Customer ' || g, 'customer' || g || '@example.com' from generate_series(1, 1000) g");
    }

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    @DisplayName("Plain CREATE INDEX wants a SHARE lock: while it waits for an open write, a new INSERT queues behind it (this documents the problem)")
    void plainCreateIndexBlocksWriters() throws Exception {
        try (Connection holder = connect("long-transaction");
             Connection builder = connect("migration");
             Connection writer = connect("app-v1")) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.executeUpdate("insert into customer (name, email) values ('Slow Request', 'slow@example.com')");
            }
            int holderPid = Probe.pid(holder);
            int builderPid = Probe.pid(builder);
            int writerPid = Probe.pid(writer);
            Future<?> build = threads.submit(() -> {
                try (Statement statement = builder.createStatement()) {
                    statement.execute("create index customer_email_idx on customer (email)");
                }
                return null;
            });
            Probe.waitUntil(() -> !Probe.blockedBy(DB, builderPid).isEmpty(), SAFETY_NET);
            Future<?> insert = threads.submit(() -> {
                try (Statement statement = writer.createStatement()) {
                    statement.executeUpdate("insert into customer (name, email) values ('New Customer', 'new@example.com')");
                }
                return null;
            });
            Probe.waitUntil(() -> insert.isDone() || !Probe.blockedBy(DB, writerPid).isEmpty(), SAFETY_NET);

            var locks = customerTableLocks(holderPid, builderPid, writerPid);
            var writerBlockedBy = Probe.blockedBy(DB, writerPid);
            holder.commit();
            build.get(60, TimeUnit.SECONDS);
            insert.get(60, TimeUnit.SECONDS);

            assertThat(locks).as("locks on customer").containsExactly(
                    holderPid + " RowExclusiveLock granted",
                    builderPid + " ShareLock waiting",
                    writerPid + " RowExclusiveLock waiting");
            assertThat(writerBlockedBy).as("pg_blocking_pids(insert)").containsExactly(builderPid);
        }
    }

    @Test
    @DisplayName("CREATE INDEX CONCURRENTLY inside a transaction fails: it cannot run inside a transaction block (SQLSTATE 25001)")
    void concurrentlyCannotRunInATransaction() throws Exception {
        try (Connection connection = connect("migration")) {
            connection.setAutoCommit(false);
            assertThatThrownBy(() -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("create index concurrently customer_email_idx on customer (email)");
                }
            }).isInstanceOfSatisfying(SQLException.class, e -> {
                assertThat(e.getSQLState()).as("SQLSTATE").isEqualTo("25001");
                assertThat(e.getMessage()).contains("cannot run inside a transaction block");
            });
            connection.rollback();
        }
    }

    @Test
    @DisplayName("A failed CREATE UNIQUE INDEX CONCURRENTLY leaves an INVALID index; IF NOT EXISTS then skips it; dropping it and building again fixes it")
    void failedConcurrentBuildLeavesAnInvalidIndex() throws Exception {
        execute("insert into customer (name, email) values ('Customer 1 again', 'customer1@example.com')");
        String build = "create unique index concurrently customer_email_key on customer (email)";

        assertThatThrownBy(() -> execute(build)).as("building it with a duplicate email")
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
        assertThat(isValid("customer_email_key")).as("customer_email_key exists and is valid").isEqualTo("false");

        execute("create unique index concurrently if not exists customer_email_key on customer (email)");
        assertThat(isValid("customer_email_key")).as("valid, after IF NOT EXISTS 'succeeded'").isEqualTo("false");

        assertThatThrownBy(() -> execute(build)).as("running the same migration again")
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("42P07"));

        execute("delete from customer where name = 'Customer 1 again'");
        execute("drop index concurrently customer_email_key");
        execute(build);
        assertThat(isValid("customer_email_key")).as("valid, after drop and build again").isEqualTo("true");
    }

    /** "true", "false", or null when there is no such index. */
    private static String isValid(String index) throws SQLException {
        String valid = text("select indisvalid::text from pg_index where indexrelid = to_regclass('" + index + "')");
        return valid;
    }
}
