package com.amigoscode.kafkaordering.support;

import com.amigoscode.kafkaordering.notification.EmailGateway;
import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Replaces the email gateway in integration tests. It remembers every email and the thread that
 * sent it. A test can make one kind of email slow: "the PAID email waits until the SHIPPED email of
 * the same order has gone out". If nothing can overtake it (because the next event is only read
 * after this email is sent), the wait ends after 2 seconds.
 */
public class ControllableEmailGateway implements EmailGateway {

    private static final long WAIT_MILLIS = 2000;

    public record Sent(String orderId, EventType type, String thread) {
    }

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private final Map<String, CountDownLatch> waitingFor = new ConcurrentHashMap<>();
    private volatile EventType slowType;
    private volatile EventType untilType;

    public void reset() {
        slowType = null;
        untilType = null;
        waitingFor.values().forEach(CountDownLatch::countDown);
        waitingFor.clear();
    }

    /** Every {@code slow} email waits until the {@code until} email of the same order is sent (at most 2 s). */
    public void slowDown(EventType slow, EventType until) {
        slowType = slow;
        untilType = until;
    }

    @Override
    public void send(OrderEvent event, String subject) {
        if (event.type() == slowType) {
            try {
                latch(event.orderId()).await(WAIT_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        sent.add(new Sent(event.orderId(), event.type(), Thread.currentThread().getName()));
        if (event.type() == untilType) {
            latch(event.orderId()).countDown();
        }
    }

    public List<Sent> sentFor(String orderId) {
        return sent.stream().filter(s -> s.orderId().equals(orderId)).toList();
    }

    public List<EventType> typesSentFor(String orderId) {
        return sentFor(orderId).stream().map(Sent::type).toList();
    }

    private CountDownLatch latch(String orderId) {
        return waitingFor.computeIfAbsent(orderId, id -> new CountDownLatch(1));
    }
}
