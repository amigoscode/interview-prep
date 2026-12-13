package com.amigoscode.kafkaretries.fulfilment;

import com.amigoscode.kafkaretries.order.EventType;
import com.amigoscode.kafkaretries.order.OrderEvent;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Stands in for the real warehouse. It answers at once, unless it has been told to time out for an
 * order: {@code timeOut("order-0042", 2)} makes the next 2 calls for that order throw
 * {@link WarehouseTimeoutException}, as a downstream system does during a short outage.
 */
@Component
public class SimulatedWarehouse implements Warehouse {

    private final Map<String, AtomicInteger> timeouts = new ConcurrentHashMap<>();
    private final Set<String> reserved = ConcurrentHashMap.newKeySet();

    /** The next {@code times} calls for this order time out. */
    public void timeOut(String orderId, int times) {
        timeouts.put(orderId, new AtomicInteger(times));
    }

    public void reset() {
        timeouts.clear();
        reserved.clear();
    }

    public boolean isReserved(String orderId) {
        return reserved.contains(orderId);
    }

    @Override
    public void apply(OrderEvent event) {
        AtomicInteger left = timeouts.get(event.orderId());
        if (left != null && left.getAndDecrement() > 0) {
            throw new WarehouseTimeoutException("warehouse did not answer within 2000 ms for " + event.orderId());
        }
        // A set: reserving the same order twice is a no-op. That makes a redelivered event harmless.
        if (event.type() == EventType.PLACED) {
            reserved.add(event.orderId());
        } else {
            reserved.remove(event.orderId());
        }
    }
}
