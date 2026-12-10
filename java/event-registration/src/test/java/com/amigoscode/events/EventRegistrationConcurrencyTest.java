package com.amigoscode.events;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Not one of the four tasks: the "safe under concurrent requests" follow-up question. Without the
 * lock these fail within a few repetitions (overbooking, duplicate positions, lost promotions).
 */
class EventRegistrationConcurrencyTest {

    static final int THREADS = 16;
    static final int PARTICIPANTS = 2_000;
    static final int CAPACITY = 50;

    @RepeatedTest(5)
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void concurrentRegistrationsNeverOverbookAndHandOutEachWaitlistPositionOnce() throws Exception {
        EventRegistration registration = new EventRegistration();
        registration.addEvent("java-101", "WORKSHOP", CAPACITY, "");

        List<Integer> results = runConcurrently(PARTICIPANTS, i ->
                registration.registerParticipant("java-101", "p" + i, "p" + i + "@example.com", "BEGINNER"));

        assertThat(results).filteredOn(r -> r == 0).hasSize(CAPACITY);
        assertThat(results).filteredOn(r -> r > 0)
                .containsExactlyInAnyOrderElementsOf(range(1, PARTICIPANTS - CAPACITY));
        assertThat(results).doesNotContain(-1);
    }

    @RepeatedTest(5)
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void concurrentCancellationsPromoteEveryWaitlistedParticipantExactlyOnce() throws Exception {
        EventRegistration registration = new EventRegistration();
        registration.addEvent("java-101", "WORKSHOP", CAPACITY, "");
        int total = CAPACITY * 3;
        for (int i = 0; i < total; i++) {
            registration.registerParticipant("java-101", "p" + i, "p" + i + "@example.com", "BEGINNER");
        }

        // Cancel the first two thirds (all 50 confirmed and the first 50 waitlisted) at once.
        List<Boolean> cancelled = runConcurrently(CAPACITY * 2, i -> registration.cancelRegistration("java-101", "p" + i));

        assertThat(cancelled).containsOnly(true);
        int confirmed = 0;
        for (int i = 0; i < total; i++) {
            confirmed += registration.findRegisteredEvents("p" + i).length;
        }
        // The last third were promoted, the event is exactly full, and nobody is left waiting.
        assertThat(confirmed).isEqualTo(CAPACITY);
        for (int i = CAPACITY * 2; i < total; i++) {
            assertThat(registration.findRegisteredEvents("p" + i)).containsExactly("java-101");
        }
        assertThat(registration.registerParticipant("java-101", "late", "late@example.com", "BEGINNER")).isEqualTo(1);
    }

    interface IndexedCall<T> {
        T call(int i);
    }

    static <T> List<T> runConcurrently(int calls, IndexedCall<T> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < calls; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call(index);
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    static List<Integer> range(int fromInclusive, int toInclusive) {
        List<Integer> values = new ArrayList<>();
        for (int i = fromInclusive; i <= toInclusive; i++) {
            values.add(i);
        }
        return values;
    }
}
