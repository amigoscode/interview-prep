package com.amigoscode.kafkaordering.order;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topic every order event goes to. Spring's KafkaAdmin creates it when the application starts,
 * if it does not exist yet.
 */
@Configuration
public class OrderTopic {

    public static final String NAME = "orders";

    @Bean
    NewTopic ordersTopic(@Value("${orders.partitions}") int partitions) {
        // One broker in this project, so one copy of each partition. Production clusters use 3.
        return TopicBuilder.name(NAME).partitions(partitions).replicas(1).build();
    }
}
