package com.amigoscode.sqltransfer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real threads, not scripted. Four threads, two sending A -> B and two sending B -> A, 50 transfers
 * of 1 each, on a fresh database where both accounts hold 1000.00. Nobody can run dry, so every
 * transfer must succeed and both accounts must end exactly where they started.
 */
final class CheckManyThreads {

    interface Variant {
        void transfer(Transfers transfers, String fromId, String toId, BigDecimal amount);
    }

    static void inBothDirectionsConserveMoney(Variant variant) throws Exception {
        Database db = new Database();
        db.createAccount("A", new BigDecimal("1000.00"));
        db.createAccount("B", new BigDecimal("1000.00"));
        Transfers transfers = new Transfers(db);
        int threads = 4, perThread = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                String from = t % 2 == 0 ? "A" : "B";
                String to = t % 2 == 0 ? "B" : "A";
                tasks.add(pool.submit(() -> {
                    for (int i = 0; i < perThread; i++) variant.transfer(transfers, from, to, BigDecimal.ONE);
                    return null;
                }));
            }
            for (Future<?> task : tasks) task.get();

            assertThat(db.balance("A")).isEqualByComparingTo("1000.00");
            assertThat(db.balance("B")).isEqualByComparingTo("1000.00");
        } finally {
            pool.shutdownNow();
            db.close();
        }
    }

    private CheckManyThreads() { }
}
