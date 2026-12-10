package com.foodtakeway.order.events;

import com.foodtakeway.order.domain.OrderNotFoundException;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
class OrderKafkaConfiguration {

    // Three partitions so three orders can be processed at once (spring.kafka.listener.concurrency).
    private static final int PARTITIONS = 3;

    @Bean
    NewTopic orderPlacedTopic() {
        return TopicBuilder.name(OrderTopics.ORDER_PLACED).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic orderProcessedTopic() {
        return TopicBuilder.name(OrderTopics.ORDER_PROCESSED).partitions(PARTITIONS).replicas(1).build();
    }

    // Same partition count as the source: the recoverer writes to the same partition number.
    @Bean
    NewTopic orderPlacedDeadLetterTopic() {
        return TopicBuilder.name(OrderTopics.ORDER_PLACED_DLT).partitions(PARTITIONS).replicas(1).build();
    }

    /**
     * Retry a failed record twice, one second apart, then park it on the dead-letter topic so one bad
     * order cannot block its partition. An unknown order id will never succeed, so it is not retried.
     * Spring Boot plugs this bean into every @KafkaListener.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> kafkaOperations) {
        var recoverer = new DeadLetterPublishingRecoverer(kafkaOperations);
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 2));
        handler.addNotRetryableExceptions(OrderNotFoundException.class);
        return handler;
    }
}
