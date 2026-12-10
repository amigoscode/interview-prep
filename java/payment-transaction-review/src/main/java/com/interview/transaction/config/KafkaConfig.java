package com.interview.transaction.config;

import com.interview.transaction.domain.InvalidAmountException;
import com.interview.transaction.domain.InvalidTransactionStateException;
import com.interview.transaction.messaging.SettlementRejectedException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * A listener failure is retried a few times (the transaction may not be committed yet), then the
 * message goes to {@code <topic>.DLT} (any partition) with the exception in its headers. Messages that can never
 * succeed skip the retries. Alert on the dead letter topic; never drop a settlement silently.
 */
@Configuration
public class KafkaConfig {

  @Bean
  public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate,
      @Value("${app.kafka.retry.interval-ms:1000}") long intervalMs,
      @Value("${app.kafka.retry.attempts:3}") long attempts) {
    DefaultErrorHandler handler = new DefaultErrorHandler(
        new DeadLetterPublishingRecoverer(kafkaTemplate,
            (record, exception) -> new TopicPartition(record.topic() + ".DLT", -1)),
        new FixedBackOff(intervalMs, attempts));
    handler.addNotRetryableExceptions(SettlementRejectedException.class, InvalidTransactionStateException.class,
        InvalidAmountException.class);
    return handler;
  }
}
