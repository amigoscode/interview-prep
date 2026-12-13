package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkadelivery.support.IntegrationTest;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.ContainerProperties.AckMode;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.kafka.listener.MessageListener;

/**
 * What Spring Kafka does when you configure nothing, checked on a plain container. Passes from the
 * start: it documents the default you go back to in Task 2.
 */
@Tag("task2")
class SpringKafkaDefaultsIT extends IntegrationTest {

    @Test
    @DisplayName("Defaults: Spring Kafka commits per batch (AckMode.BATCH) and starts its consumers with enable.auto.commit=false, although the Kafka client's own default is true")
    void batchAckModeAndNoAutoCommit() {
        String topic = "defaults-" + UUID.randomUUID().toString().substring(0, 6);
        createTopic(topic, 1);
        Map<String, Object> config = new HashMap<>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        AtomicReference<Map<String, Object>> used = new AtomicReference<>();
        DefaultKafkaConsumerFactory<String, String> factory = new DefaultKafkaConsumerFactory<>(config) {
            @Override
            protected Consumer<String, String> createKafkaConsumer(Map<String, Object> configProps) {
                used.set(Map.copyOf(configProps));   // the configuration the container really gives the client
                return super.createKafkaConsumer(configProps);
            }
        };
        ContainerProperties properties = new ContainerProperties(topic);
        properties.setGroupId(topic);
        properties.setMessageListener((MessageListener<String, String>) record -> { });
        KafkaMessageListenerContainer<String, String> container = new KafkaMessageListenerContainer<>(factory, properties);
        try {
            container.start();
            await().atMost(Duration.ofSeconds(30)).until(() -> used.get() != null);
        } finally {
            container.stop();
        }

        // With a group id, as every consumer in a group has. (Without one the client switches auto commit off.)
        Map<String, Object> plainClient = new HashMap<>(config);
        plainClient.put(ConsumerConfig.GROUP_ID_CONFIG, topic);
        boolean clientDefault = new ConsumerConfig(plainClient).getBoolean(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG);
        assertThat(properties.getAckMode()).as("ack mode of a container nobody configured").isEqualTo(AckMode.BATCH);
        assertThat(clientDefault).as("enable.auto.commit when the Kafka client is left alone").isTrue();
        assertThat(String.valueOf(used.get().get(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG)))
                .as("enable.auto.commit in the configuration the container gave the client").isEqualTo("false");
    }
}
