package com.amigoscode.kafkaretries.email;

import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderTopics;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The email service's consumer, consumer group "emails": one email per order event. It reads the
 * same topic as fulfilment, in its own group, so it gets every event too.
 *
 * <p>When sending fails, the container's error handler retries the record where it is, and every
 * email behind it on the partition waits (Task 5).
 */
@Component
public class EmailListener {

    public static final String ID = "emails";
    public static final String GROUP = "emails";
    /** Retry topics are named after the main topic. Fulfilment's dead letters already use orders-dlt. Not used yet (Task 5). */
    public static final String RETRY_TOPIC = OrderTopics.ORDERS + "-emails-retry";
    public static final String DEAD_LETTERS = OrderTopics.ORDERS + "-emails-dlt";

    private final EmailGateway emails;
    private final List<String> deadLettered = new CopyOnWriteArrayList<>();

    public EmailListener(EmailGateway emails) {
        this.emails = emails;
    }

    @KafkaListener(id = ID, groupId = GROUP, topics = OrderTopics.ORDERS,
            concurrency = "${emails.concurrency}", autoStartup = "${emails.auto-startup:true}")
    public void on(ConsumerRecord<String, OrderEvent> record) {
        emails.send(record.value());
    }

    /** Order ids whose email ended in the dead letter topic, in the order they arrived there. Nothing adds to it yet (Task 5). */
    public List<String> deadLettered() {
        return List.copyOf(deadLettered);
    }
}
