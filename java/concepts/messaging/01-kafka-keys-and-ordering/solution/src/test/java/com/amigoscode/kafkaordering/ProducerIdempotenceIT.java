package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkaordering.support.IntegrationTest;
import java.util.List;
import org.apache.kafka.clients.admin.ProducerState;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task5")
class ProducerIdempotenceIT extends IntegrationTest {

    @Test
    @DisplayName("Idempotence: the order service's producer runs with enable.idempotence=true, acks=all and at most 5 requests in flight")
    void producerKeepsTheSafeDefaults() {
        // This is how KafkaProducer reads its own configuration, including the rules that switch
        // idempotence off when another setting conflicts with it.
        ProducerConfig config = new ProducerConfig(producerFactory.getConfigurationProperties());

        assertThat(config.getBoolean(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG)).as("enable.idempotence").isTrue();
        assertThat(config.getString(ProducerConfig.ACKS_CONFIG)).as("acks").isIn("all", "-1");
        assertThat(config.getInt(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION)).as("max.in.flight.requests.per.connection")
                .isLessThanOrEqualTo(5);
    }

    @Test
    @DisplayName("Idempotence: the broker tracks the order service's producer by producer id, which only an idempotent producer has")
    void brokerKnowsTheProducer() throws Exception {
        String topic = "idempotence-" + newOrderIds("t5d", 1).getFirst();
        createTopic(topic, 1);
        TopicPartition partition = new TopicPartition(topic, 0);

        kafka.send(topic, "order-1", "order-1:CREATED").get();

        List<ProducerState> producers = admin.describeProducers(List.of(partition)).partitionResult(partition).get().activeProducers();
        assertThat(producers).as("producers the broker tracks on " + partition).hasSize(1);
        assertThat(producers.getFirst().producerId()).as("producer id").isNotNegative();
        assertThat(producers.getFirst().lastSequence()).as("sequence number of the last batch").isZero();
    }
}
