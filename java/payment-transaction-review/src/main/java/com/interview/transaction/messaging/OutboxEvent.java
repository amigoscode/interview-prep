package com.interview.transaction.messaging;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * An event waiting to be sent. It is written in the same database transaction as the change it
 * describes, so either both exist or neither does; {@link OutboxRelay} sends it to Kafka afterwards.
 */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, updatable = false)
  private String eventId;

  @Column(nullable = false, updatable = false)
  private String topic;

  @Column(nullable = false, updatable = false)
  private String messageKey;

  @Column(nullable = false, updatable = false)
  private String eventType;

  @Column(nullable = false, updatable = false, length = 4000)
  private String payload;

  @Column(nullable = false, updatable = false)
  private Instant createdAt;

  private Instant publishedAt;

  protected OutboxEvent() {
    // for JPA
  }

  public OutboxEvent(String eventId, String topic, String messageKey, String eventType, String payload,
      Instant createdAt) {
    this.eventId = eventId;
    this.topic = topic;
    this.messageKey = messageKey;
    this.eventType = eventType;
    this.payload = payload;
    this.createdAt = createdAt;
  }

  public void markPublished(Instant now) {
    this.publishedAt = now;
  }

  public Long getId() { return id; }
  public String getEventId() { return eventId; }
  public String getTopic() { return topic; }
  public String getMessageKey() { return messageKey; }
  public String getEventType() { return eventType; }
  public String getPayload() { return payload; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getPublishedAt() { return publishedAt; }
}
