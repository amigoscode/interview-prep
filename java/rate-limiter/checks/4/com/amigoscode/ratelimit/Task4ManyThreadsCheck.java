package com.amigoscode.ratelimit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 4: Many Threads. Run with: ./mvnw test -Dcheck=4 */
class Task4ManyThreadsCheck {

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void exactlyBucketSizeCallsSucceedUnderContention() throws Exception {
        Clock frozen = Clock.fixed(Instant.parse("2026-09-19T10:00:00Z"), ZoneOffset.UTC);
        RateLimiter limiter = new RateLimiter(50, 0, frozen);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return limiter.tryAcquire("alice");
            }));
        }
        start.countDown();
        long allowed = 0;
        for (Future<Boolean> r : results) if (r.get()) allowed++;
        pool.shutdown();

        assertThat(allowed).isEqualTo(50);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void firstCallsForANewClientCreateOneBucket() throws Exception {
        Clock frozen = Clock.fixed(Instant.parse("2026-09-19T10:00:00Z"), ZoneOffset.UTC);
        RateLimiter limiter = new RateLimiter(1, 0, frozen);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            results.add(pool.submit(() -> { start.await(); return limiter.tryAcquire("fresh"); }));
        }
        start.countDown();
        long allowed = 0;
        for (Future<Boolean> r : results) if (r.get()) allowed++;
        pool.shutdown();

        assertThat(allowed).isEqualTo(1); // two buckets would have allowed two
    }

    /*
     * The two tests above follow the story, but a race needs two threads inside the same few
     * nanoseconds, so they catch a missing lock only now and then. The two below give the race
     * far more chances: every thread calls in a tight loop, all at once.
     */

    /** 200,000 calls for 100,000 tokens. A lost "tokens -= 1" would let more than 100,000 in. */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void hammeringOneBigBucketAdmitsExactlyItsSize() throws Exception {
        Clock frozen = Clock.fixed(Instant.parse("2026-09-19T10:00:00Z"), ZoneOffset.UTC);
        RateLimiter limiter = new RateLimiter(100_000, 0, frozen);

        long allowed = countAllowedOnEightThreads(() -> {
            long mine = 0;
            for (int i = 0; i < 25_000; i++) if (limiter.tryAcquire("alice")) mine++;
            return mine;
        });

        assertThat(allowed).isEqualTo(100_000);
    }

    /** 10,000 new clients, each called by 8 threads at once. Each must get exactly one bucket. */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void manyNewClientsAtOnceGetOneBucketEach() throws Exception {
        Clock frozen = Clock.fixed(Instant.parse("2026-09-19T10:00:00Z"), ZoneOffset.UTC);
        RateLimiter limiter = new RateLimiter(1, 0, frozen);

        long allowed = countAllowedOnEightThreads(() -> {
            long mine = 0;
            for (int i = 0; i < 10_000; i++) if (limiter.tryAcquire("client-" + i)) mine++;
            return mine;
        });

        assertThat(allowed).isEqualTo(10_000); // a client with two buckets is let in twice
    }

    /** Starts eight copies of the task at the same moment and adds up what they return. */
    private static long countAllowedOnEightThreads(Callable<Long> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> results = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            results.add(pool.submit(() -> { start.await(); return task.call(); }));
        }
        start.countDown();
        long allowed = 0;
        for (Future<Long> r : results) allowed += r.get();
        pool.shutdown();
        return allowed;
    }
}
