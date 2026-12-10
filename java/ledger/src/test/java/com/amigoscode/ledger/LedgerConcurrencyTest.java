package com.amigoscode.ledger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Story 3. The test the interviewer wants to see. Run it against a version of Ledger.transfer
 * that locks in caller order instead of id order and it hangs: that is the deadlock.
 */
class LedgerConcurrencyTest {

    private static final int THREADS = 16;
    private static final int TRANSFERS_PER_THREAD = 2_000;

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock() throws Exception {
        Ledger ledger = new Ledger();
        ledger.open("A", new BigDecimal("1000.00"));
        ledger.open("B", new BigDecimal("1000.00"));

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            boolean forward = t % 2 == 0;
            tasks.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < TRANSFERS_PER_THREAD; i++) {
                    try {
                        if (forward) ledger.transfer("A", "B", BigDecimal.ONE);
                        else         ledger.transfer("B", "A", BigDecimal.ONE);
                    } catch (InsufficientFundsException expectedWhenOneSideRunsDry) {
                        // fine: the rule held, no overdraft
                    }
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> task : tasks) task.get(); // surfaces any exception from a worker
        pool.shutdown();
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        BigDecimal total = ledger.balance("A").add(ledger.balance("B"));
        assertThat(total).isEqualByComparingTo("2000.00");
        assertThat(ledger.balance("A").signum()).isGreaterThanOrEqualTo(0);
        assertThat(ledger.balance("B").signum()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void concurrentWithdrawalsNeverOverdraw() throws Exception {
        // 100 rounds. Each round: a new account with 8.00, and 16 threads that each withdraw 1.00
        // at the same moment. Exactly 8 may succeed. Many rounds, because one race can miss.
        Ledger ledger = new Ledger();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        for (int round = 0; round < 100; round++) {
            String id = "acc" + round;
            ledger.open(id, new BigDecimal("8.00"));
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        ledger.withdraw(id, BigDecimal.ONE);
                        return true;
                    } catch (InsufficientFundsException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            long succeeded = 0;
            for (Future<Boolean> r : results) if (r.get()) succeeded++;

            assertThat(succeeded).as("round %d", round).isEqualTo(8);   // exactly the money that was there
            assertThat(ledger.balance(id)).isEqualByComparingTo("0");
        }
        pool.shutdown();
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void concurrentTransfersOutOfOneAccountNeverOverdraw() throws Exception {
        Ledger ledger = new Ledger();
        ledger.open("A", new BigDecimal("1000.00"));
        ledger.open("B", BigDecimal.ZERO);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {        // 16 x 125 = 2000 attempts to move 1.00 out of 1000.00
            results.add(pool.submit(() -> {
                start.await();
                int succeeded = 0;
                for (int i = 0; i < 125; i++) {
                    try {
                        ledger.transfer("A", "B", BigDecimal.ONE);
                        succeeded++;
                    } catch (InsufficientFundsException expectedOnceAIsEmpty) {
                        // fine: the rule held
                    }
                }
                return succeeded;
            }));
        }
        start.countDown();
        int succeeded = 0;
        for (Future<Integer> r : results) succeeded += r.get();
        pool.shutdown();

        assertThat(succeeded).isEqualTo(1000);     // exactly the money that was there
        assertThat(ledger.balance("A")).isEqualByComparingTo("0");
        assertThat(ledger.balance("B")).isEqualByComparingTo("1000.00");
    }

    /**
     * "Without serialising the whole bank", proved. The test thread holds A's lock, so a transfer
     * A -> B has to wait. A transfer C -> D shares no account with it and must still go through.
     * With one lock for the whole ledger (or synchronized on transfer) the waiting A -> B holds
     * that lock, C -> D queues behind it, and the get below times out.
     */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void aTransferWaitingForOneAccountDoesNotBlockUnrelatedAccounts() throws Exception {
        Ledger ledger = new Ledger();
        for (String id : List.of("A", "B", "C", "D")) ledger.open(id, new BigDecimal("100.00"));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        ReentrantLock lockOfA = ledger.find("A").lock;
        Future<?> aToB;
        lockOfA.lock();
        try {
            aToB = pool.submit(() -> ledger.transfer("A", "B", BigDecimal.ONE));
            while (!lockOfA.hasQueuedThreads()) Thread.onSpinWait();   // A -> B is now waiting for A

            Future<?> cToD = pool.submit(() -> ledger.transfer("C", "D", BigDecimal.ONE));
            cToD.get(5, TimeUnit.SECONDS);   // a TimeoutException here means the whole ledger is locked
            assertThat(aToB.isDone()).as("A -> B still waits for A's lock").isFalse();
        } finally {
            lockOfA.unlock();
        }
        aToB.get(5, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(ledger.balance("A")).isEqualByComparingTo("99.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("101.00");
        assertThat(ledger.balance("C")).isEqualByComparingTo("99.00");
        assertThat(ledger.balance("D")).isEqualByComparingTo("101.00");
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void transfersOnUnrelatedAccountsAllLand() throws Exception {
        // Sixteen threads, each on its own pair of accounts. Every transfer must land. This does
        // not prove the pairs ran in parallel; the test above does that.
        Ledger ledger = new Ledger();
        for (int i = 0; i < THREADS * 2; i++) ledger.open("acc" + i, new BigDecimal("5000"));

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            String from = "acc" + (2 * t), to = "acc" + (2 * t + 1);
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < TRANSFERS_PER_THREAD; i++) ledger.transfer(from, to, BigDecimal.ONE);
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();

        for (int t = 0; t < THREADS; t++) {
            assertThat(ledger.balance("acc" + (2 * t))).isEqualByComparingTo(String.valueOf(5000 - TRANSFERS_PER_THREAD));
            assertThat(ledger.balance("acc" + (2 * t + 1))).isEqualByComparingTo(String.valueOf(5000 + TRANSFERS_PER_THREAD));
        }
    }
}
