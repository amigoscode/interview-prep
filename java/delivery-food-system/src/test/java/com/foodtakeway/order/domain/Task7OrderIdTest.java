package com.foodtakeway.order.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 7: ids are "ORD-" + UUID, so they never collide, even across threads. */
class Task7OrderIdTest {

    @Test
    void idIsReadableAndCarriesAUuid() {
        Order order = Order.place("a@example.com", BigDecimal.TEN);
        assertThat(order.getOrderId()).matches("ORD-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    }

    @Test
    void hundredThousandIdsFromEightThreadsAreAllDifferent() {
        Set<String> ids = ConcurrentHashMap.newKeySet();
        IntStream.range(0, 100_000).parallel().forEach(i -> ids.add(Order.newOrderId()));
        assertThat(ids).hasSize(100_000);
    }
}
