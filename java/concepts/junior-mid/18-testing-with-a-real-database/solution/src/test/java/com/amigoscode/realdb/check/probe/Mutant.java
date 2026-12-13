package com.amigoscode.realdb.check.probe;

import java.sql.Connection;
import java.sql.Statement;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import javax.sql.DataSource;

/**
 * A bug from start/, put back into the fixed code while your test suite runs. A good suite fails when
 * one of these is switched on: it "catches" the bug. Only the checks switch them on, never your
 * normal test runs.
 *
 * <p>Three of them replace one repository method (see {@link MutantPostProcessor}). The fourth puts
 * the database back the way it was before V2__allow_audiobooks.sql: it adds a constraint that rejects
 * AUDIOBOOK, but only in a database whose schema was built by Flyway. A schema that Hibernate made up
 * for H2 never had the migration in the first place.
 */
public enum Mutant {

    TOP_RATED("BookRepository.findTopRated without NULLS LAST: unrated books come first on Postgres"),
    MISSING_MIGRATION("V2__allow_audiobooks.sql removed: the database rejects AUDIOBOOK"),
    ON_CONFLICT("SubscriberRepository.subscribe with ON CONFLICT (email): no index matches it"),
    SHELF_ORDER("BookRepository.findByShelf without ORDER BY: the database picks the order");

    private static final String CONSTRAINT = "realdb_check_no_audiobook";

    private static volatile Mutant active;
    private static final Set<DataSource> CHANGED = Collections.newSetFromMap(new IdentityHashMap<>());

    private final String description;

    Mutant(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }

    static Mutant active() {
        return active;
    }

    static void activate(Mutant mutant) {
        active = mutant;
    }

    /** Switches every mutant off and puts back any database that was changed. */
    static synchronized void deactivate() {
        active = null;
        for (DataSource dataSource : CHANGED) {
            run(dataSource, "alter table book drop constraint if exists " + CONSTRAINT);
        }
        CHANGED.clear();
    }

    /** Called before each test class: puts the database bug into this context's database if needed. */
    static synchronized void prepareDatabase(DataSource dataSource, Recording.DatabaseInfo database) {
        if (active != MISSING_MIGRATION || dataSource == null || CHANGED.contains(dataSource)) {
            return;
        }
        if (!database.isPostgres() || !database.flywaySchema()) {
            return;
        }
        run(dataSource, "alter table book drop constraint if exists " + CONSTRAINT);
        run(dataSource, "alter table book add constraint " + CONSTRAINT + " check (format <> 'AUDIOBOOK') not valid");
        CHANGED.add(dataSource);
    }

    private static void run(DataSource dataSource, String sql) {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            statement.execute("set lock_timeout = '5s'");
            try {
                statement.execute(sql);
            } finally {
                statement.execute("reset lock_timeout");
            }
        } catch (Exception e) {
            // The database is gone (its context was closed) or has no book table: nothing to change.
        }
    }
}
