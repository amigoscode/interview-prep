package com.amigoscode.outbox.billing;

import com.amigoscode.outbox.order.OrderEvent;
import com.amigoscode.outbox.order.OrderTopic;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The billing service's consumer, in the consumer group "billing". It reads with
 * isolation.level=read_committed (application.properties), so it never sees records of an aborted
 * Kafka transaction.
 */
@Component
public class BillingListener {

    /** The listener container's id. KafkaListenerEndpointRegistry finds it by this name. */
    public static final String ID = "billing";
    public static final String GROUP = "billing";

    private final Billing billing;
    /** Records handled per order id, so the demo and the tests know when billing has caught up. */
    private final Map<String, AtomicInteger> handled = new ConcurrentHashMap<>();
    private final AtomicInteger handledTotal = new AtomicInteger();

    public BillingListener(Billing billing) {
        this.billing = billing;
    }

    @KafkaListener(id = ID, groupId = GROUP, topics = OrderTopic.NAME, autoStartup = "${billing.auto-startup:true}")
    public void on(ConsumerRecord<String, String> record) {
        OrderEvent event = OrderEvent.parse(record.value());
        billing.handle(OrderEvent.eventId(record.headers()), event);
        handled.computeIfAbsent(event.orderId(), id -> new AtomicInteger()).incrementAndGet();
        handledTotal.incrementAndGet();
    }

    /** How many records of this order billing has handled, duplicates included. */
    public int handled(String orderId) {
        AtomicInteger count = handled.get(orderId);
        return count == null ? 0 : count.get();
    }

    /** How many records billing has handled since the application started. */
    public int handledTotal() {
        return handledTotal.get();
    }
}
