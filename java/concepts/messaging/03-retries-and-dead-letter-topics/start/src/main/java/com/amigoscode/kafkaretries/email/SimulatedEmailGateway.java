package com.amigoscode.kafkaretries.email;

import com.amigoscode.kafkaretries.order.EventType;
import com.amigoscode.kafkaretries.order.OrderEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Stands in for the mail provider. It "sends" at once and remembers every email in the order it was
 * sent, unless it has been told to time out: {@code timeOut("order-0042", PLACED, 1)} makes the next
 * call for that email throw {@link EmailTimeoutException}.
 */
@Component
public class SimulatedEmailGateway implements EmailGateway {

    /** One email that went out. */
    public record Sent(String orderId, EventType type) {
    }

    private final Map<String, AtomicInteger> timeouts = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
    private final List<Sent> sent = new CopyOnWriteArrayList<>();

    public void timeOut(String orderId, EventType type, int times) {
        timeouts.put(orderId + ":" + type, new AtomicInteger(times));
    }

    public void reset() {
        timeouts.clear();
        calls.clear();
        sent.clear();
    }

    /** How often send was called for this email, failed or not. */
    public int attempts(String orderId, EventType type) {
        AtomicInteger count = calls.get(orderId + ":" + type);
        return count == null ? 0 : count.get();
    }

    /** The emails of these orders that went out, in the order they went out. */
    public List<Sent> sentFor(Collection<String> orderIds) {
        List<Sent> result = new ArrayList<>();
        for (Sent s : sent) {
            if (orderIds.contains(s.orderId())) {
                result.add(s);
            }
        }
        return result;
    }

    @Override
    public void send(OrderEvent event) {
        String key = event.orderId() + ":" + event.type();
        calls.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        AtomicInteger left = timeouts.get(key);
        if (left != null && left.getAndDecrement() > 0) {
            throw new EmailTimeoutException("mail provider did not answer within 5000 ms for " + key);
        }
        sent.add(new Sent(event.orderId(), event.type()));
    }
}
