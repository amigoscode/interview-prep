package com.interview.transaction.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interview.transaction.domain.Transaction;
import com.interview.transaction.repository.OutboxEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the event to the outbox inside the caller's transaction (MANDATORY: calling it without one is a
 * bug). Nothing here talks to Kafka, so a slow or missing broker never slows down or fails a write.
 */
@Component
public class TransactionEventPublisher {

  public static final String TOPIC = "transaction-events";

  private final OutboxEventRepository outbox;
  private final ObjectMapper objectMapper;
  private final Clock clock;

  public TransactionEventPublisher(OutboxEventRepository outbox, ObjectMapper objectMapper, Clock clock) {
    this.outbox = outbox;
    this.objectMapper = objectMapper;
    this.clock = clock;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public TransactionEvent publish(EventType type, Transaction transaction, long amount) {
    Instant now = clock.instant();
    TransactionEvent event = new TransactionEvent(UUID.randomUUID(), type, TransactionEvent.SCHEMA_VERSION,
        transaction.getId(), transaction.getMerchantId(), transaction.getReference(),
        transaction.getStatus().name(), amount, transaction.getCurrency(), now);
    outbox.save(new OutboxEvent(event.eventId().toString(), TOPIC, String.valueOf(transaction.getId()),
        type.name(), toJson(event), now));
    return event;
  }

  private String toJson(TransactionEvent event) {
    try {
      return objectMapper.writeValueAsString(event);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Could not serialise event " + event.eventId(), e);
    }
  }
}
