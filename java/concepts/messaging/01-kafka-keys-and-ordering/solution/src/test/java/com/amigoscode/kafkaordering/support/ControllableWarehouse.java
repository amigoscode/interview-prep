package com.amigoscode.kafkaordering.support;

import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.shipping.Warehouse;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Replaces the slow warehouse in integration tests. It takes no time, unless a test holds back one
 * partition: then the consumer that owns that partition stops at its next event until the test
 * releases it. That is how a test makes one consumer slower than the others on purpose, instead of
 * hoping it happens.
 */
public class ControllableWarehouse implements Warehouse {

    private final Map<Integer, AtomicInteger> arrivals = new ConcurrentHashMap<>();
    private volatile int heldPartition = -1;
    private volatile CountDownLatch gate;

    public void reset() {
        release();
        arrivals.clear();
    }

    /** The consumer of this partition stops at its next event until {@link #release()}. */
    public void holdPartition(int partition) {
        gate = new CountDownLatch(1);
        heldPartition = partition;
    }

    public void release() {
        heldPartition = -1;
        CountDownLatch current = gate;
        if (current != null) {
            current.countDown();
        }
    }

    /** How many events of this partition have reached the warehouse, held or not. */
    public int arrivals(int partition) {
        AtomicInteger count = arrivals.get(partition);
        return count == null ? 0 : count.get();
    }

    @Override
    public void handle(OrderEvent event, int partition) {
        arrivals.computeIfAbsent(partition, p -> new AtomicInteger()).incrementAndGet();
        CountDownLatch current = gate;
        if (partition == heldPartition && current != null) {
            try {
                current.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
