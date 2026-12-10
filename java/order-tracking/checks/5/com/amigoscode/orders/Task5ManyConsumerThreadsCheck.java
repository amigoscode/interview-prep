package com.amigoscode.orders;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.amigoscode.orders.OrderState.ACCEPTED;
import static com.amigoscode.orders.OrderState.CANCELLED;
import static com.amigoscode.orders.OrderState.DELIVERED;
import static com.amigoscode.orders.OrderState.PICKED_UP;
import static com.amigoscode.orders.OrderState.RECEIVED;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 5: Many Consumer Threads. 8 consumer threads, many orders, every event delivered twice, in
 * random order. Run with: ./mvnw test -Dcheck=5
 */
class Task5ManyConsumerThreadsCheck {

    static final Instant NOW = Instant.parse("2026-09-19T18:00:00Z");
    static final int ORDERS = 2_000;
    static final int THREADS = 8;

    /**
     * Where the threads meet. One order at a time: an order's deliveries sit together in the
     * stream, so the 8 threads work on the same order at once, and a missing per-order lock shows.
     * All orders shuffled: the threads work on different orders at once and meet in the shared
     * aggregates (restaurant counts, delivery times), so a missing lock there shows.
     */
    enum Layout { ONE_ORDER_AT_A_TIME, ALL_ORDERS_SHUFFLED }

    @ParameterizedTest
    @EnumSource(Layout.class)
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void stateStaysConsistentAndEachEventTakesEffectExactlyOnce(Layout layout) throws Exception {
        Clock frozen = Clock.fixed(NOW, ZoneOffset.UTC);
        OrderTracker tracker = new OrderTracker(frozen, ORDERS);

        List<OrderEvent> events = new ArrayList<>();
        List<OrderEvent> stream = new ArrayList<>();
        Random random = new Random(42);
        for (int i = 0; i < ORDERS; i++) {
            List<OrderEvent> lifecycle = lifecycle(i);
            events.addAll(lifecycle);
            List<OrderEvent> deliveries = new ArrayList<>(lifecycle);
            deliveries.addAll(lifecycle);                        // at-least-once: every event twice
            Collections.shuffle(deliveries, random);             // and in any order
            stream.addAll(deliveries);
        }
        if (layout == Layout.ALL_ORDERS_SHUFFLED) Collections.shuffle(stream, random);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ApplyResult>> futures = new ArrayList<>();
        for (OrderEvent event : stream) {
            futures.add(pool.submit(() -> {
                start.await();
                return tracker.apply(event);
            }));
        }
        start.countDown();
        Map<String, Integer> nonDuplicates = new HashMap<>();
        int duplicates = 0;
        for (int i = 0; i < stream.size(); i++) {
            ApplyResult result = futures.get(i).get();
            if (result instanceof ApplyResult.Duplicate) duplicates++;
            else nonDuplicates.merge(stream.get(i).eventId(), 1, Integer::sum);
        }
        pool.shutdown();

        // Each eventId was processed exactly once; its twin was reported as a duplicate.
        assertThat(duplicates).isEqualTo(events.size());
        assertThat(nonDuplicates).hasSize(events.size()).allSatisfy((id, n) -> assertThat(n).isEqualTo(1));

        // Accept-the-latest: whatever the interleaving, every order ends in its last state.
        for (int i = 0; i < ORDERS; i++) {
            assertThat(tracker.stateOf("o" + i)).contains(i % 2 == 0 ? DELIVERED : CANCELLED);
        }

        // Every order counted once for its restaurant, however many threads saw it first.
        assertThat(tracker.topRestaurants(10)).containsExactly(
                new RestaurantCount("r0", ORDERS / 4), new RestaurantCount("r1", ORDERS / 4),
                new RestaurantCount("r2", ORDERS / 4), new RestaurantCount("r3", ORDERS / 4));

        // Every delivered order recorded exactly once: the average is the average of the 1,000
        // deliveries. A delivery recorded twice, or lost, would move it.
        List<Duration> deliveryTimes = events.stream()
                .filter(e -> e.state() == DELIVERED)
                .map(e -> Duration.between(e.order().placedAt(), e.occurredAt()))
                .toList();
        Duration sum = deliveryTimes.stream().reduce(Duration.ZERO, Duration::plus);
        assertThat(deliveryTimes).hasSize(ORDERS / 2);
        assertThat(tracker.averageDeliveryTime()).contains(sum.dividedBy(deliveryTimes.size()));
        assertThat(tracker.lateOrdersPerZone()).isEmpty();
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void racingFirstEventsForOneOrderCreateItOnce() throws Exception {
        Clock frozen = Clock.fixed(NOW, ZoneOffset.UTC);
        OrderTracker tracker = new OrderTracker(frozen);
        OrderDetails details = new OrderDetails("r1", "z1", NOW, NOW.plus(Duration.ofMinutes(30)));

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ApplyResult>> futures = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            OrderEvent received = new OrderEvent("same-event", "o1", 1, RECEIVED, NOW, details);
            futures.add(pool.submit(() -> { start.await(); return tracker.apply(received); }));
        }
        start.countDown();
        int applied = 0;
        for (Future<ApplyResult> f : futures) if (f.get() instanceof ApplyResult.Applied) applied++;
        pool.shutdown();

        assertThat(applied).isEqualTo(1);
        assertThat(tracker.topRestaurants(1)).containsExactly(new RestaurantCount("r1", 1));
    }

    /**
     * Even orders are delivered after 20 to 30 minutes, so a delivery counted twice moves the
     * average; odd orders are cancelled after acceptance.
     */
    private static List<OrderEvent> lifecycle(int i) {
        String orderId = "o" + i;
        Instant placedAt = NOW.minus(Duration.ofMinutes(30));
        OrderDetails details = new OrderDetails("r" + (i % 4), "z" + (i % 3), placedAt, placedAt.plus(Duration.ofMinutes(45)));
        List<OrderState> states = i % 2 == 0
                ? List.of(RECEIVED, ACCEPTED, PICKED_UP, DELIVERED)
                : List.of(RECEIVED, ACCEPTED, CANCELLED);
        List<OrderEvent> events = new ArrayList<>();
        for (int s = 0; s < states.size(); s++) {
            boolean last = s == states.size() - 1;
            Instant at = placedAt.plus(last ? Duration.ofMinutes(20).plusSeconds(i % 600) : Duration.ofMinutes(s * 5L));
            events.add(new OrderEvent(orderId + "-e" + s, orderId, s + 1, states.get(s), at, details));
        }
        return events;
    }
}
