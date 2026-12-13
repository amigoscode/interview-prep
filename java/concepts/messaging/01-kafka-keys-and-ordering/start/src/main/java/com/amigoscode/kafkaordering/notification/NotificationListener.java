package com.amigoscode.kafkaordering.notification;

import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.order.OrderTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The notification service's consumer: it emails the customer about every event of their order.
 * It reads the same topic as shipping, in its own consumer group, so it gets every event too.
 */
@Component
public class NotificationListener {

    public static final String ID = "notifications";
    public static final String GROUP = "notifications";

    private final CustomerNotifier notifier;

    public NotificationListener(CustomerNotifier notifier) {
        this.notifier = notifier;
    }

    @KafkaListener(id = ID, groupId = GROUP, topics = OrderTopic.NAME,
            concurrency = "${notifications.concurrency}", autoStartup = "${notifications.auto-startup:true}")
    public void on(ConsumerRecord<String, String> record) {
        notifier.emailCustomer(OrderEvent.parse(record.value()));
    }
}
