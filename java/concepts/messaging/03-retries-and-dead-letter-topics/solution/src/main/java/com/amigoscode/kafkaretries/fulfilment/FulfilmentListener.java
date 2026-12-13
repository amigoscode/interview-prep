package com.amigoscode.kafkaretries.fulfilment;

import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderTopics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The fulfilment service's consumer, consumer group "fulfilment": it checks each order event and
 * asks the warehouse to reserve (or release) the stock. When this method throws, the container's
 * error handler decides what happens next: try again, give up, or send the record somewhere else.
 */
@Component
public class FulfilmentListener {

    /** The listener container's id. KafkaListenerEndpointRegistry finds it by this name. */
    public static final String ID = "fulfilment";
    public static final String GROUP = "fulfilment";

    private final OrderValidator validator;
    private final Warehouse warehouse;
    private final FulfilmentLog log;

    public FulfilmentListener(OrderValidator validator, Warehouse warehouse, FulfilmentLog log) {
        this.validator = validator;
        this.warehouse = warehouse;
        this.log = log;
    }

    @KafkaListener(id = ID, groupId = GROUP, topics = OrderTopics.ORDERS,
            concurrency = "${fulfilment.concurrency}", autoStartup = "${fulfilment.auto-startup:true}")
    public void on(ConsumerRecord<String, OrderEvent> record) {
        int attempt = log.attempt(record);
        OrderEvent event = record.value();
        validator.validate(event);
        warehouse.apply(event);
        log.done(record, attempt);
    }
}
