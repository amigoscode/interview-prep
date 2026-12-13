package com.amigoscode.outbox.naive;

import com.amigoscode.outbox.order.Order;
import com.amigoscode.outbox.order.OrderEvent;
import com.amigoscode.outbox.order.Orders;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The second obvious fix: a Kafka transaction. This service has its own KafkaTemplate with a
 * transactional producer. When it sends inside a Spring transaction, Spring Kafka starts a Kafka
 * transaction and synchronises it with the database transaction: Kafka commits right after the
 * database has committed, and aborts if the database rolls back.
 *
 * <p>That is two commits, one after the other. Nothing makes them atomic: placeOrderKafkaFirst
 * shows the other order, and the other gap.
 * Do not fix this one. ./demo --scenario kafka-tx uses it.
 */
@Service
public class KafkaTransactionOrderService implements DisposableBean {

    private final Orders orders;
    private final DefaultKafkaProducerFactory<String, String> transactionalProducers;
    private final KafkaTemplate<String, String> kafka;

    public KafkaTransactionOrderService(Orders orders, ProducerFactory<String, String> producerFactory) {
        this.orders = orders;
        // The same settings as the application's producer, plus a transactional.id prefix. Not a
        // bean, so it does not replace the producer factory Spring Boot configures for everybody else.
        Map<String, Object> config = new HashMap<>(producerFactory.getConfigurationProperties());
        // A new transactional producer starts with initTransactions(), which waits until the broker
        // has finished the last transaction of the same transactional.id. After a failed commit
        // that takes a few seconds, more than the 1 second max.block.ms of the other producers.
        config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 10_000);
        this.transactionalProducers = new DefaultKafkaProducerFactory<>(config);
        // Unique per start of the application: a transaction that a failed commit left open keeps its
        // transactional.id busy until the broker aborts it, after transaction.timeout.ms (60 s).
        this.transactionalProducers.setTransactionIdPrefix("order-service-tx-" + UUID.randomUUID().toString().substring(0, 8) + "-");
        this.kafka = new KafkaTemplate<>(transactionalProducers);
    }

    @Transactional
    public void placeOrder(Order order) {
        orders.insert(order);
        // Joins the database transaction: committed after it, or aborted with it.
        kafka.send(OrderEvent.placed(order.id()).toRecord(UUID.randomUUID().toString()));
        orders.reserveStock(order.sku(), order.quantity());
    }

    /**
     * The other way round: a Kafka transaction of its own, committed right here, before the
     * database transaction. With {@code @Transactional("kafkaTransactionManager")} on a method that
     * this one calls, you get the same order: Kafka first, then the database.
     */
    @Transactional
    public void placeOrderKafkaFirst(Order order) {
        orders.insert(order);
        kafka.executeInTransaction(template -> template.send(OrderEvent.placed(order.id()).toRecord(UUID.randomUUID().toString())));
        orders.reserveStock(order.sku(), order.quantity());
    }

    /** Its producer factory, so KafkaOutage can replace its producers after an outage. */
    public DefaultKafkaProducerFactory<String, String> producerFactory() {
        return transactionalProducers;
    }

    @Override
    public void destroy() {
        transactionalProducers.destroy();
    }
}
