package com.amigoscode.migrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.migrations.deploy.Probe;
import com.amigoscode.migrations.support.PostgresTest;
import java.sql.Connection;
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

/**
 * Task 4, the facts. These pass from the start: they pin down what Postgres 17 does, so you can quote it.
 * A table rewrite is detected by its file: Postgres writes a rewritten table to a new file, so
 * pg_class.relfilenode changes.
 */
@Tag("task4")
class LockQueueIT extends PostgresTest {

    private static final Duration SAFETY_NET = Duration.ofSeconds(30);

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @BeforeEach
    void customers() throws Exception {
        resetDatabase();
        execute("create table customer (id bigserial primary key, name text not null, code int not null, nickname varchar(50))");
        execute("insert into customer (name, code, nickname) select 'Customer ' || g, g, 'c' || g from generate_series(1, 1000) g");
    }

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    @DisplayName("No lock_timeout: an ALTER TABLE waiting behind an open transaction makes a plain SELECT queue behind it (this documents the problem)")
    void selectQueuesBehindTheWaitingAlter() throws Exception {
        try (Connection holder = connect("long-transaction");
             Connection migration = connect("migration");
             Connection reader = connect("app-v1")) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.executeQuery("select count(*) from customer").close();
            }
            int holderPid = Probe.pid(holder);
            int migrationPid = Probe.pid(migration);
            int readerPid = Probe.pid(reader);

            migration.setAutoCommit(false);
            Future<?> alter = threads.submit(() -> {
                try (Statement statement = migration.createStatement()) {
                    statement.execute("alter table customer add column loyalty_points int not null default 0");
                }
                return null;
            });
            Probe.waitUntil(() -> !Probe.blockedBy(DB, migrationPid).isEmpty(), SAFETY_NET);
            Future<?> select = threads.submit(() -> {
                try (Statement statement = reader.createStatement()) {
                    statement.executeQuery("select * from customer where id = 1").close();
                }
                return null;
            });
            Probe.waitUntil(() -> select.isDone() || !Probe.blockedBy(DB, readerPid).isEmpty(), SAFETY_NET);

            var locks = customerTableLocks(holderPid, migrationPid, readerPid);
            var migrationBlockedBy = Probe.blockedBy(DB, migrationPid);
            var readerBlockedBy = Probe.blockedBy(DB, readerPid);
            holder.rollback();
            alter.get(60, TimeUnit.SECONDS);
            migration.rollback();
            select.get(60, TimeUnit.SECONDS);

            assertThat(locks).as("locks on customer").containsExactly(
                    holderPid + " AccessShareLock granted",
                    migrationPid + " AccessExclusiveLock waiting",
                    readerPid + " AccessShareLock waiting");
            assertThat(migrationBlockedBy).as("pg_blocking_pids(migration)").containsExactly(holderPid);
            assertThat(readerBlockedBy).as("pg_blocking_pids(select): it waits for the migration, not for the old transaction").containsExactly(migrationPid);
        }
    }

    @Test
    @DisplayName("Postgres 17: ADD COLUMN ... NOT NULL DEFAULT 0 does not rewrite the table, and neither does DEFAULT now()")
    void constantDefaultIsMetadataOnly() throws Exception {
        assertThat(rewrites("alter table customer add column loyalty_points int not null default 0")).as("rewrites with default 0").isFalse();
        assertThat(rewrites("alter table customer add column joined_at timestamptz not null default now()")).as("rewrites with default now()").isFalse();
        assertThat(rewrites("alter table customer add column note text")).as("rewrites with no default").isFalse();
    }

    @Test
    @DisplayName("Postgres 17: ADD COLUMN with a volatile default (clock_timestamp(), gen_random_uuid()) rewrites the whole table")
    void volatileDefaultRewrites() throws Exception {
        assertThat(rewrites("alter table customer add column seen_at timestamptz not null default clock_timestamp()")).as("rewrites with clock_timestamp()").isTrue();
        assertThat(rewrites("alter table customer add column public_id uuid not null default gen_random_uuid()")).as("rewrites with gen_random_uuid()").isTrue();
    }

    @Test
    @DisplayName("Postgres 17: changing int to bigint rewrites the table; widening varchar(50) to varchar(100) or to text does not")
    void typeChanges() throws Exception {
        assertThat(rewrites("alter table customer alter column code type bigint")).as("rewrites int -> bigint").isTrue();
        assertThat(rewrites("alter table customer alter column nickname type varchar(100)")).as("rewrites varchar(50) -> varchar(100)").isFalse();
        assertThat(rewrites("alter table customer alter column nickname type text")).as("rewrites varchar(100) -> text").isFalse();
    }

    private static boolean rewrites(String alter) throws Exception {
        String before = text("select relfilenode from pg_class where oid = 'customer'::regclass");
        execute(alter);
        String after = text("select relfilenode from pg_class where oid = 'customer'::regclass");
        return !before.equals(after);
    }
}
