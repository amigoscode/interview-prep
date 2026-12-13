package com.amigoscode.kafkaretries.fulfilment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * What happens when a listener throws. Spring Boot gives this error handler to every
 * {@code @KafkaListener} that uses the default container factory.
 */
@Configuration
public class ErrorHandling {

    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<String, Object> kafka,
                                     @Value("${fulfilment.retry.attempts}") int attempts,
                                     @Value("${fulfilment.retry.backoff-ms}") long backoffMs) {
        // After the last attempt, publish the record to <topic>-dlt, same partition, with headers
        // that say what went wrong, then commit its offset so the partition moves on.
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafka);
        // FixedBackOff counts RETRIES: attempts - 1 of them, after the first attempt.
        DefaultErrorHandler handler = new DefaultErrorHandler(deadLetters, new FixedBackOff(backoffMs, attempts - 1));
        // A broken business rule will be just as broken on the next try: straight to the DLT.
        // (MalformedOrderException arrives wrapped in a DeserializationException, which is never retried.)
        handler.addNotRetryableExceptions(InvalidOrderException.class);
        return handler;
    }
}
