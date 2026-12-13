package com.amigoscode.kafkaretries.fulfilment;

import org.springframework.context.annotation.Configuration;

/**
 * What happens when a listener throws. Spring Boot gives a CommonErrorHandler bean defined here to
 * every {@code @KafkaListener} that uses the default container factory.
 *
 * <p>TODO Task 3: there is no bean yet, so every listener container falls back to Spring Kafka's
 * default error handler. Task 1 shows what that does.
 */
@Configuration
public class ErrorHandling {
}
