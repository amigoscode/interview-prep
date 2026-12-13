package com.amigoscode.kafkaordering.shipping;

import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.order.OrderTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The shipping service's consumer. It belongs to the consumer group "shipping" and runs
 * {@code shipping.concurrency} consumers, each on its own thread. Kafka gives each partition of the
 * topic to exactly one consumer of the group.
 */
@Component
public class ShippingListener {

    /** The listener container's id. KafkaListenerEndpointRegistry finds it by this name. */
    public static final String ID = "shipping";
    public static final String GROUP = "shipping";

    private final Warehouse warehouse;
    private final OrderTracker tracker;

    public ShippingListener(Warehouse warehouse, OrderTracker tracker) {
        this.warehouse = warehouse;
        this.tracker = tracker;
    }

    @KafkaListener(id = ID, groupId = GROUP, topics = OrderTopic.NAME,
            concurrency = "${shipping.concurrency}", autoStartup = "${shipping.auto-startup:true}")
    public void on(ConsumerRecord<String, String> record) {
        OrderEvent event = OrderEvent.parse(record.value());
        warehouse.handle(event, record.partition());
        tracker.apply(event, record.partition(), record.offset(), record.key());
    }
}
