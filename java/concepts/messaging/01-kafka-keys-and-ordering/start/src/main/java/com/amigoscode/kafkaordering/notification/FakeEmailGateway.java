package com.amigoscode.kafkaordering.notification;

import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Does not send anything: it takes between 0 and {@code notifications.email-ms} milliseconds, like
 * a mail server that is sometimes fast and sometimes not, and remembers what each customer got.
 */
@Component
public class FakeEmailGateway implements EmailGateway {

    private final long maxMillis;
    private final Map<String, List<EventType>> sent = new ConcurrentHashMap<>();

    public FakeEmailGateway(@Value("${notifications.email-ms}") long maxMillis) {
        this.maxMillis = maxMillis;
    }

    @Override
    public void send(OrderEvent event, String subject) {
        if (maxMillis > 0) {
            try {
                Thread.sleep(ThreadLocalRandom.current().nextLong(maxMillis + 1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        sent.computeIfAbsent(event.orderId(), id -> new CopyOnWriteArrayList<>()).add(event.type());
    }

    /** The emails one customer got, in the order they were sent. */
    public List<EventType> sentFor(String orderId) {
        return List.copyOf(sent.getOrDefault(orderId, List.of()));
    }
}
