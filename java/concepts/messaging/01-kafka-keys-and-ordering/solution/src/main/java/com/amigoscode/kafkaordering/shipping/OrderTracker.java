package com.amigoscode.kafkaordering.shipping;

import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The shipping service's view of every order: a small state machine per order.
 *
 * <pre>
 *   NEW --CREATED--> CREATED --PAID--> PAID --SHIPPED--> SHIPPED
 *                       |
 *                       +--CANCELLED--> CANCELLED
 * </pre>
 *
 * An event that arrives in the wrong state (SHIPPED while the order is not PAID yet) is recorded
 * as out of order. Then it is applied anyway, the way a lot of real code does it
 * ({@code order.setStatus(event.type())}): the last event to arrive wins.
 */
@Component
public class OrderTracker {

    public enum Status { NEW, CREATED, PAID, SHIPPED, CANCELLED }

    /** One event as the shipping consumer received it. */
    public record Received(EventType type, int partition, long offset, String key, String thread) {
    }

    /** The first event of an order that arrived too early, for example "SHIPPED before PAID". */
    public record Violation(EventType arrived, EventType before) {

        public String label() {
            return before == null ? arrived + " arrived twice" : arrived + " before " + before;
        }
    }

    /** A snapshot of one order. */
    public record OrderView(String orderId, Status status, List<Received> received, Violation firstViolation) {

        public boolean inOrder() {
            return firstViolation == null;
        }

        public List<EventType> types() {
            return received.stream().map(Received::type).toList();
        }
    }

    private static final class Timeline {
        private Status status = Status.NEW;
        private final List<Received> received = new ArrayList<>();
        private Violation firstViolation;
    }

    private final Map<String, Timeline> orders = new ConcurrentHashMap<>();

    public void apply(OrderEvent event, int partition, long offset, String key) {
        Timeline timeline = orders.computeIfAbsent(event.orderId(), id -> new Timeline());
        synchronized (timeline) {
            timeline.received.add(new Received(event.type(), partition, offset, key, Thread.currentThread().getName()));
            if (timeline.status != requiredStatus(event.type()) && timeline.firstViolation == null) {
                timeline.firstViolation = new Violation(event.type(), mustComeAfter(event.type()));
            }
            timeline.status = statusAfter(event.type());
        }
    }

    public Optional<OrderView> order(String orderId) {
        Timeline timeline = orders.get(orderId);
        if (timeline == null) {
            return Optional.empty();
        }
        synchronized (timeline) {
            return Optional.of(new OrderView(orderId, timeline.status, List.copyOf(timeline.received), timeline.firstViolation));
        }
    }

    /** How many events of these orders the consumer has handled so far. */
    public int receivedCount(Collection<String> orderIds) {
        return orderIds.stream().mapToInt(id -> order(id).map(view -> view.received().size()).orElse(0)).sum();
    }

    public List<OrderView> orders(Collection<String> orderIds) {
        return orderIds.stream().map(this::order).flatMap(Optional::stream).toList();
    }

    public void clear() {
        orders.clear();
    }

    /** The status an order must be in for this event to be the next one. */
    static Status requiredStatus(EventType type) {
        return switch (type) {
            case CREATED -> Status.NEW;
            case PAID, CANCELLED -> Status.CREATED;
            case SHIPPED -> Status.PAID;
        };
    }

    /** The event that has to come before this one. */
    static EventType mustComeAfter(EventType type) {
        return switch (type) {
            case CREATED -> null;
            case PAID, CANCELLED -> EventType.CREATED;
            case SHIPPED -> EventType.PAID;
        };
    }

    static Status statusAfter(EventType type) {
        return Status.valueOf(type.name());
    }
}
