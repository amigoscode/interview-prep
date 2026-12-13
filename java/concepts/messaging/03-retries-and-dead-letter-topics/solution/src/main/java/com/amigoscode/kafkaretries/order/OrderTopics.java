package com.amigoscode.kafkaretries.order;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topics of this project. Spring's KafkaAdmin creates them when the application starts, if they
 * do not exist yet. The broker in compose.yaml never creates a topic by itself.
 */
@Configuration
public class OrderTopics {

    public static final String ORDERS = "orders";

    /** Where DeadLetterPublishingRecoverer sends a record by default: the topic name + "-dlt". */
    public static final String DEAD_LETTERS = ORDERS + "-dlt";

    @Bean
    NewTopic ordersTopic(@Value("${orders.partitions}") int partitions) {
        // One broker in this project, so one copy of each partition. Production clusters use 3.
        return TopicBuilder.name(ORDERS).partitions(partitions).replicas(1).build();
    }

    @Bean
    NewTopic deadLetterTopic(@Value("${orders.partitions}") int partitions) {
        // The recoverer writes a dead letter to the SAME partition number it came from, so the
        // dead letter topic needs at least as many partitions as orders.
        return TopicBuilder.name(DEAD_LETTERS).partitions(partitions).replicas(1).build();
    }
}
