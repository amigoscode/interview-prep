package com.amigoscode.migrations.backfill;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * V3 of expand and contract, shipped with v3. Copies name into full_name for every row that does not
 * have one yet. Flyway reads the version and description from the class name, like a .sql file name.
 *
 * <p>Not in a transaction: {@link Backfill} commits after every batch itself. That also means a crash
 * halfway leaves some rows done. Backfill only touches rows where full_name is null, so running it again
 * simply carries on.
 */
public class V3__Backfill_full_name extends BaseJavaMigration {

    private final int batchSize;

    public V3__Backfill_full_name(int batchSize) {
        this.batchSize = batchSize;
    }

    @Override
    public boolean canExecuteInTransaction() {
        return false;
    }

    @Override
    public void migrate(Context context) throws Exception {
        Backfill.run(context.getConnection(), batchSize, Backfill.Listener.NONE);
    }
}
