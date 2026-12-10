package com.interview.transaction.messaging;

import com.interview.transaction.repository.OutboxEventRepository;
import java.time.Clock;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends outbox events to Kafka in the order they were written, keyed by transaction id so every event
 * of one transaction lands on the same partition, in order. It waits for the broker's acknowledgement
 * before marking an event sent, and stops at the first failure so it never skips ahead.
 *
 * <p>Delivery is at least once: if the app dies between the send and the update, the event is sent
 * again. Consumers deduplicate on the event id. With several instances, add {@code FOR UPDATE SKIP
 * LOCKED} to the poll or run the relay on one leader; until then two instances may both send an event.
 */
@Component
@ConditionalOnProperty(name = "app.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
  private static final int BATCH_SIZE = 100;

  private final OutboxEventRepository outbox;
  private final KafkaTemplate<String, String> kafkaTemplate;
  private final Clock clock;

  public OutboxRelay(OutboxEventRepository outbox, KafkaTemplate<String, String> kafkaTemplate, Clock clock) {
    this.outbox = outbox;
    this.kafkaTemplate = kafkaTemplate;
    this.clock = clock;
  }

  @Scheduled(fixedDelayString = "${app.outbox.relay.interval-ms:2000}")
  public int relay() {
    int sent = 0;
    for (OutboxEvent event : outbox.findByPublishedAtIsNullOrderByIdAsc(Limit.of(BATCH_SIZE))) {
      try {
        kafkaTemplate.send(event.getTopic(), event.getMessageKey(), event.getPayload()).get(10, TimeUnit.SECONDS);
      } catch (Exception e) {
        if (e instanceof InterruptedException) {
          Thread.currentThread().interrupt();
        }
        // one line per attempt (the broker may be down for a while); the stack trace at debug
        log.warn("Could not publish outbox event {} ({} for transaction {}), will retry: {}",
            event.getEventId(), event.getEventType(), event.getMessageKey(), e.toString());
        log.debug("Publish failure for outbox event {}", event.getEventId(), e);
        return sent;
      }
      event.markPublished(clock.instant());
      outbox.save(event);
      sent++;
    }
    return sent;
  }
}
