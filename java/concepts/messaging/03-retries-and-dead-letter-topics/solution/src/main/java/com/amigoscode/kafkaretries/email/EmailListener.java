package com.amigoscode.kafkaretries.email;

import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderTopics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.stereotype.Component;

/**
 * The email service's consumer, consumer group "emails": one email per order event. It reads the
 * same topic as fulfilment, in its own group, so it gets every event too.
 *
 * <p>A failed email does not hold up the partition: {@code @RetryableTopic} moves it to a retry
 * topic and the listener carries on with the next record. The price is order: an email that is
 * retried arrives after the ones behind it.
 */
@Component
public class EmailListener {

    public static final String ID = "emails";
    public static final String GROUP = "emails";
    /** Retry topics are named after the main topic. Fulfilment's dead letters already use orders-dlt. */
    public static final String RETRY_TOPIC = OrderTopics.ORDERS + "-emails-retry";
    public static final String DEAD_LETTERS = OrderTopics.ORDERS + "-emails-dlt";

    private final EmailGateway emails;
    private final List<String> deadLettered = new CopyOnWriteArrayList<>();

    public EmailListener(EmailGateway emails) {
        this.emails = emails;
    }

    @RetryableTopic(attempts = "${emails.attempts}", backOff = @BackOff(delayString = "${emails.retry-delay-ms}"),
            retryTopicSuffix = "-emails-retry", dltTopicSuffix = "-emails-dlt",
            numPartitions = "${orders.partitions}", replicationFactor = "1",
            autoStartDltHandler = "${emails.auto-startup:true}")
    @KafkaListener(id = ID, groupId = GROUP, topics = OrderTopics.ORDERS,
            concurrency = "${emails.concurrency}", autoStartup = "${emails.auto-startup:true}")
    public void on(ConsumerRecord<String, OrderEvent> record) {
        emails.send(record.value());
    }

    /**
     * Called once for every email that ends in orders-emails-dlt. Without a method of your own,
     * Spring Kafka 4.0.2 uses a built-in one that fails unless the container acknowledges manually,
     * and a failing DLT handler sends the record to the dead letter topic again, and again.
     */
    @DltHandler
    public void onDeadLetter(ConsumerRecord<String, OrderEvent> record) {
        // A real service would raise an alert here. This one remembers the order id.
        deadLettered.add(record.key());
    }

    /** Order ids whose email ended in the dead letter topic, in the order they arrived there. */
    public List<String> deadLettered() {
        return List.copyOf(deadLettered);
    }
}
