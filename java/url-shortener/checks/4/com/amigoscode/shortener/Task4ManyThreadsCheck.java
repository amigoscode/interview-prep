package com.amigoscode.shortener;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 4: Many Threads. Run with: ./mvnw test -Dcheck=4 */
class Task4ManyThreadsCheck {

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void twentyThreadsShorteningTheSameUrlCreateExactlyOneCode() throws Exception {
        AtomicInteger generated = new AtomicInteger();
        // A real generator can be slow (a database sequence, an id service). 20 ms here makes the
        // gap in a get-then-put version wide enough that this test catches it every time.
        CodeGenerator slowCounting = () -> {
            int n = generated.incrementAndGet();
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            return "c" + n;
        };
        UrlShortener s = new UrlShortener(slowCounting);

        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return s.shorten("https://amigoscode.com/java");
            }));
        }
        start.countDown();
        Set<String> codes = new HashSet<>();
        for (Future<String> r : results) codes.add(r.get());
        pool.shutdown();

        assertThat(codes).hasSize(1);
        assertThat(generated.get()).isEqualTo(1);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void manyThreadsManyUrlsStayConsistent() throws Exception {
        UrlShortener s = new UrlShortener();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < 2_000; i++) {
                    String url = "https://example.com/" + (i % 500);
                    String code = s.shorten(url);
                    assertThat(s.expand(code)).contains(url);
                }
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();
    }

    /**
     * Half the time the generator offers the newest code again, so two threads with different
     * URLs keep racing for the same code. putIfAbsent lets exactly one of them claim it; the
     * other retries. The coin flip stops one thread from always being the one that loses.
     */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void differentUrlsRacingForTheSameCodeNeverShareIt() throws Exception {
        AtomicLong newest = new AtomicLong();
        CodeGenerator oftenRepeats = () ->
            "c" + (ThreadLocalRandom.current().nextBoolean() ? newest.get() : newest.incrementAndGet());
        UrlShortener s = new UrlShortener(oftenRepeats);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> results = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int thread = t;
            results.add(pool.submit(() -> {
                start.await();
                List<String> codes = new ArrayList<>();
                for (int i = 0; i < 2_000; i++) codes.add(s.shorten("https://example.com/" + thread + "/" + i));
                return codes;
            }));
        }
        start.countDown();
        Set<String> distinct = new HashSet<>();
        for (int t = 0; t < 8; t++) {
            List<String> codes = results.get(t).get();
            for (int i = 0; i < codes.size(); i++) {
                assertThat(s.expand(codes.get(i))).contains("https://example.com/" + t + "/" + i);
                distinct.add(codes.get(i));
            }
        }
        pool.shutdown();
        assertThat(distinct).hasSize(8 * 2_000);
    }
}
