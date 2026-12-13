package com.amigoscode.outbox.fault;

import com.amigoscode.outbox.naive.KafkaTransactionOrderService;
import com.amigoscode.outbox.order.OrderTopic;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.stereotype.Component;

/**
 * Makes Kafka refuse every record sent to the orders topic, and accept them again, for the demo
 * and the tests.
 *
 * <p>How: max.message.bytes=1 on the topic. The broker then rejects every batch with
 * RecordTooLargeException and stores nothing. What matters is what the order service sees, and it
 * is the same as with a broker that is down: send() returns at once, and a moment later, in the
 * background, the record fails. (A demo cannot pull a network cable, and pausing the container is
 * worse: a request that reached the paused broker is still written when it wakes up, after the
 * producer has already reported it as failed.)
 *
 * <p>The setting takes a moment to reach the broker, so both methods wait until a probe topic with
 * the same setting refuses (or accepts) a record before they return. A refused batch of several
 * records also leaves the producer resynchronising its sequence numbers, and the first record
 * after the outage could fail as well. To keep the counts exact, end() gives the order service
 * fresh producers.
 */
@Component
public class KafkaOutage {

    private static final String PROBE = "outage-probe";

    private final String bootstrapServers;
    private final List<DefaultKafkaProducerFactory<String, String>> producerFactories;
    private volatile boolean active;

    public KafkaOutage(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers,
                       ProducerFactory<String, String> producerFactory, KafkaTransactionOrderService kafkaTransactions) {
        this.bootstrapServers = bootstrapServers;
        this.producerFactories = List.of((DefaultKafkaProducerFactory<String, String>) producerFactory, kafkaTransactions.producerFactory());
    }

    /** From now on Kafka refuses every record sent to the orders topic. */
    public synchronized void start() {
        active = true;
        change("1");
        waitForProbe(false);
    }

    /** Kafka accepts records on the orders topic again. */
    public synchronized void end() {
        change(null);
        waitForProbe(true);
        producerFactories.forEach(DefaultKafkaProducerFactory::reset);
        active = false;
    }

    public boolean isActive() {
        return active;
    }

    private void change(String maxMessageBytes) {
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
            try {
                admin.createTopics(List.of(new NewTopic(PROBE, 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                if (!(e.getCause() instanceof TopicExistsException)) {
                    throw e;
                }
            }
            AlterConfigOp op = maxMessageBytes == null
                    ? new AlterConfigOp(new ConfigEntry(TopicConfig.MAX_MESSAGE_BYTES_CONFIG, ""), AlterConfigOp.OpType.DELETE)
                    : new AlterConfigOp(new ConfigEntry(TopicConfig.MAX_MESSAGE_BYTES_CONFIG, maxMessageBytes), AlterConfigOp.OpType.SET);
            Map<ConfigResource, Collection<AlterConfigOp>> changes = new HashMap<>();
            changes.put(new ConfigResource(ConfigResource.Type.TOPIC, OrderTopic.NAME), List.of(op));
            changes.put(new ConfigResource(ConfigResource.Type.TOPIC, PROBE), List.of(op));
            admin.incrementalAlterConfigs(changes).all().get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new IllegalStateException("Could not change the topic configuration: " + e.getMessage(), e);
        }
    }

    /** Sends probe records until one is accepted (accepted = true) or refused (accepted = false). */
    private void waitForProbe(boolean accepted) {
        Map<String, Object> config = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ProducerConfig.CLIENT_ID_CONFIG, "outage-probe",
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.LINGER_MS_CONFIG, 0);
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(config)) {
            while (true) {
                boolean ok;
                try {
                    producer.send(new ProducerRecord<>(PROBE, "probe")).get(10, TimeUnit.SECONDS);
                    ok = true;
                } catch (ExecutionException e) {
                    ok = false;
                }
                if (ok == accepted) {
                    return;
                }
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("Kafka did not " + (accepted ? "accept" : "refuse") + " records within 30 seconds");
                }
                Thread.sleep(50);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IllegalStateException("Kafka did not answer the probe within 10 seconds", e);
        }
    }
}
