package com.amigoscode.kafkaretries.fulfilment;

import com.amigoscode.kafkaretries.order.OrderEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;

/**
 * Remembers every attempt the fulfilment listener made and every event it finished, in order. The
 * demo prints it and the tests assert on it. A real service would have metrics here.
 */
@Component
public class FulfilmentLog {

    /** One finished event: which record it was and on which attempt it went through. */
    public record Done(String orderId, String type, String topic, int partition, long offset, int attempt) {
    }

    private final Map<String, AtomicInteger> attemptsByRecord = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> attemptsByOrder = new ConcurrentHashMap<>();
    private final List<Done> done = new CopyOnWriteArrayList<>();

    /** Counts one more attempt at this record and returns its number: 1 the first time. */
    public int attempt(ConsumerRecord<String, ?> record) {
        String key = record.topic() + "-" + record.partition() + "@" + record.offset();
        int attempt = attemptsByRecord.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        attemptsByOrder.computeIfAbsent(String.valueOf(record.key()), k -> new AtomicInteger()).incrementAndGet();
        return attempt;
    }

    public void done(ConsumerRecord<String, OrderEvent> record, int attempt) {
        done.add(new Done(record.value().orderId(), record.value().type().name(), record.topic(),
                record.partition(), record.offset(), attempt));
    }

    /** Every attempt at every event with this key (order id), failed or not. */
    public int attemptsFor(String orderId) {
        AtomicInteger count = attemptsByOrder.get(orderId);
        return count == null ? 0 : count.get();
    }

    /** The events of these orders that went through, in the order they went through. */
    public List<Done> doneFor(Collection<String> orderIds) {
        List<Done> result = new ArrayList<>();
        for (Done d : done) {
            if (orderIds.contains(d.orderId())) {
                result.add(d);
            }
        }
        return result;
    }

    public int doneCount(Collection<String> orderIds) {
        return doneFor(orderIds).size();
    }

    public void reset() {
        attemptsByRecord.clear();
        attemptsByOrder.clear();
        done.clear();
    }
}
