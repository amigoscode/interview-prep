package com.amigoscode.pool.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

/**
 * Calls a Spring bean directly from several threads at the same moment: no HTTP, no web request, so
 * nothing but the bean itself decides when a connection is taken and given back.
 */
public final class Calls<T> {

    private final ExecutorService threads;
    private final List<Future<T>> futures = new ArrayList<>();
    private final AtomicInteger failed = new AtomicInteger();

    private Calls(int count) {
        threads = Executors.newFixedThreadPool(count);
    }

    public static <T> Calls<T> start(int count, IntFunction<Callable<T>> call) {
        Calls<T> calls = new Calls<>(count);
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 1; i <= count; i++) {
            Callable<T> task = call.apply(i);
            calls.futures.add(calls.threads.submit(() -> {
                go.await();
                try {
                    return task.call();
                } catch (Exception e) {
                    calls.failed.incrementAndGet();
                    throw e;
                }
            }));
        }
        go.countDown();
        return calls;
    }

    /** Calls that have already thrown. */
    public int failed() {
        return failed.get();
    }

    /** Waits for every call. Returns what each threw, or null when it returned normally. */
    public List<Throwable> finish() {
        List<Throwable> errors = new ArrayList<>();
        try {
            for (Future<T> future : futures) {
                try {
                    future.get(60, TimeUnit.SECONDS);
                    errors.add(null);
                } catch (ExecutionException e) {
                    errors.add(e.getCause());
                } catch (Exception e) {
                    errors.add(e);
                }
            }
            return errors;
        } finally {
            threads.shutdownNow();
        }
    }
}
