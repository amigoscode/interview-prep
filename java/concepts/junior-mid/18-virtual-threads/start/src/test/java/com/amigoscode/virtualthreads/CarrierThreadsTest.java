package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.virtualthreads.threads.InFlightRequests;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 3. Plain Java, no Spring: what the JVM does with a virtual thread that blocks. These tests
 * pass from the start. They document what ./inspect shows you.
 */
@Tag("task3")
class CarrierThreadsTest {

    private static final int THREADS = 1_000;

    private final CountDownLatch gate = new CountDownLatch(1);
    private final Set<String> carriers = ConcurrentHashMap.newKeySet();
    private final List<Thread> threads = new ArrayList<>();

    @BeforeEach
    void startThousandBlockedVirtualThreads() {
        // Once unrecorded, so the JDK has loaded the classes it needs before we look.
        Thread.ofVirtual().start(() -> InFlightRequests.carrierOf(Thread.currentThread()));
        for (int i = 0; i < THREADS; i++) {
            threads.add(Thread.ofVirtual().name("blocked-", i).start(() -> {
                carriers.add(InFlightRequests.carrierOf(Thread.currentThread()));
                try {
                    gate.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(10))
                .until(() -> threads.stream().allMatch(thread -> thread.getState() == Thread.State.WAITING));
    }

    @AfterEach
    void releaseThem() throws InterruptedException {
        gate.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
    }

    @Test
    @DisplayName("Unmount: 1,000 virtual threads are blocked at the same moment, and not one of them is holding a carrier thread")
    void blockedVirtualThreadsAreUnmounted() {
        List<String> mounted = threads.stream().filter(thread -> InFlightRequests.carrierOf(thread) != null)
                .map(Thread::toString).toList();

        assertThat(mounted).as("blocked virtual threads that are still mounted on a carrier").isEmpty();
        assertThat(threads.getFirst().toString()).as("a blocked virtual thread, as toString() prints it").endsWith("/waiting");
    }

    @Test
    @DisplayName("Carriers: those 1,000 virtual threads ran on a handful of carrier threads (about one per CPU core), not on 1,000 OS threads")
    void aHandfulOfCarriers() {
        assertThat(carriers).as("carrier threads").allSatisfy(carrier -> assertThat(carrier).startsWith("ForkJoinPool"));
        assertThat(carriers.size()).as("carrier threads used by %d virtual threads", THREADS).isLessThan(THREADS / 10);
    }
}
