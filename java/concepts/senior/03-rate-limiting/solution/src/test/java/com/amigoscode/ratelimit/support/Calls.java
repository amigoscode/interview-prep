package com.amigoscode.ratelimit.support;

import com.amigoscode.ratelimit.ratelimit.Decision;
import com.amigoscode.ratelimit.ratelimit.Policy;
import com.amigoscode.ratelimit.ratelimit.RateLimiter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Sends requests straight at one or more limiter instances, all released at the same moment. */
public final class Calls {

    public static final Policy FREE = new Policy("free", 100, Duration.ofSeconds(60));

    /** How many requests were allowed and rejected. */
    public record Tally(int allowed, int rejected) {
    }

    private Calls() {
    }

    /** {@code requests} calls for {@code subject}, spread round-robin over the instances, all at once. */
    public static Tally atOnce(List<? extends RateLimiter> instances, String subject, Policy policy, int requests) {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Decision>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < requests; i++) {
                RateLimiter instance = instances.get(i % instances.size());
                futures.add(pool.submit(() -> {
                    go.await(10, TimeUnit.SECONDS);
                    return instance.tryAcquire(subject, policy);
                }));
            }
            go.countDown();
        }
        return tally(futures.stream().map(Calls::get).toList());
    }

    public static Tally atOnce(RateLimiter instance, String subject, Policy policy, int requests) {
        return atOnce(List.of(instance), subject, policy, requests);
    }

    /** One after the other, on one instance. */
    public static Tally inTurn(RateLimiter instance, String subject, Policy policy, int requests) {
        List<Decision> decisions = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            decisions.add(instance.tryAcquire(subject, policy));
        }
        return tally(decisions);
    }

    private static Tally tally(List<Decision> decisions) {
        int allowed = (int) decisions.stream().filter(Decision::allowed).count();
        return new Tally(allowed, decisions.size() - allowed);
    }

    private static Decision get(Future<Decision> future) {
        try {
            return future.get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
