package com.interview.transaction.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.interview.transaction.ApiTestSupport;
import com.interview.transaction.domain.InvalidAmountException;
import com.interview.transaction.domain.InvalidTransactionStateException;
import com.interview.transaction.domain.TransactionNotFoundException;
import com.interview.transaction.domain.Transaction;
import com.interview.transaction.repository.OutboxEventRepository;
import com.interview.transaction.repository.TransactionRepository;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.IllegalTransactionStateException;

/**
 * Task 6: make the events reliable. Without a broker: the outbox rows, the relay against a mocked
 * KafkaTemplate, and the listener called directly. Task6KafkaIntegrationTest runs the same against a
 * real (embedded) broker.
 */
class Task6ReliableEventsTest extends ApiTestSupport {

  @Autowired
  OutboxEventRepository outbox;

  @Autowired
  SettlementListener listener;

  @Autowired
  Clock clock;

  @Autowired
  TransactionEventPublisher publisher;

  @Autowired
  TransactionRepository transactionRepository;

  private List<OutboxEvent> eventsOf(long id) {
    return outbox.findByMessageKeyOrderByIdAsc(String.valueOf(id));
  }

  @Test
  void everyChangeWritesOneTypedEventKeyedByTransactionId() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);
    refund(MERCHANT_A, id, 2_500, null).andExpect(status().isCreated());
    long voided = create(MERCHANT_A, 500);
    send(post(URL + "/" + voided + "/void"), MERCHANT_A).andExpect(status().isOk());

    assertThat(eventsOf(id)).extracting(OutboxEvent::getEventType)
        .containsExactly("TRANSACTION_AUTHORIZED", "TRANSACTION_CAPTURED", "REFUND_CREATED");
    assertThat(eventsOf(voided)).extracting(OutboxEvent::getEventType)
        .containsExactly("TRANSACTION_AUTHORIZED", "TRANSACTION_VOIDED");

    JsonNode refundEvent = objectMapper.readTree(eventsOf(id).get(2).getPayload());
    assertThat(refundEvent.get("eventId").asText()).isEqualTo(eventsOf(id).get(2).getEventId());
    assertThat(refundEvent.get("type").asText()).isEqualTo("REFUND_CREATED");
    assertThat(refundEvent.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(refundEvent.get("transactionId").asLong()).isEqualTo(id);
    assertThat(refundEvent.get("amount").asLong()).as("the refund amount, not the transaction's").isEqualTo(2_500);
    assertThat(refundEvent.get("status").asText()).isEqualTo("PARTIALLY_REFUNDED");
    assertThat(eventsOf(id)).allSatisfy(e -> {
      assertThat(e.getTopic()).isEqualTo("transaction-events");
      assertThat(e.getPayload()).doesNotContain(CARD_NUMBER).doesNotContainIgnoringCase("cvv")
          .doesNotContain("cardNumber");
    });
  }

  @Test
  void theOutboxWriteRefusesToRunOutsideTheCallersTransaction() {
    Transaction seed = transactionRepository.findById(1L).orElseThrow();

    assertThatThrownBy(() -> publisher.publish(EventType.TRANSACTION_VOIDED, seed, 1))
        .as("an event committed on its own could outlive a change that rolls back")
        .isInstanceOf(IllegalTransactionStateException.class);
  }

  @Test
  void aFailedChangeWritesNoEvent() throws Exception {
    long id = createCaptured(MERCHANT_A, 100);
    refund(MERCHANT_A, id, 500, null).andExpect(status().isUnprocessableEntity());
    send(post(URL + "/" + id + "/void"), MERCHANT_A).andExpect(status().isConflict());

    assertThat(eventsOf(id)).extracting(OutboxEvent::getEventType)
        .containsExactly("TRANSACTION_AUTHORIZED", "TRANSACTION_CAPTURED");
  }

  @Test
  @SuppressWarnings("unchecked")
  void theRelaySendsInOrderKeyedByTransactionAndStopsAtTheFirstFailure() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);
    refund(MERCHANT_A, id, 1_000, null).andExpect(status().isCreated());
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    CompletableFuture<SendResult<String, String>> ok = CompletableFuture.completedFuture(null);
    when(kafka.send(eq("transaction-events"), anyString(), anyString())).thenReturn(ok);
    when(kafka.send("transaction-events", String.valueOf(id), eventsOf(id).get(1).getPayload()))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
    OutboxRelay relay = new OutboxRelay(outbox, kafka, clock);

    while (relay.relay() > 0) {
      // drains every event written before ours, stops at the failure
    }

    assertThat(eventsOf(id).get(0).getPublishedAt()).isNotNull();
    assertThat(eventsOf(id).get(1).getPublishedAt()).as("failed, kept for the next run").isNull();
    assertThat(eventsOf(id).get(2).getPublishedAt()).as("never sent ahead of an earlier event").isNull();

    when(kafka.send("transaction-events", String.valueOf(id), eventsOf(id).get(1).getPayload())).thenReturn(ok);
    while (relay.relay() > 0) {
      // drains the rest
    }
    assertThat(eventsOf(id)).allSatisfy(e -> assertThat(e.getPublishedAt()).isNotNull());
  }

  @Test
  void aRedeliveredSettlementIsAppliedOnce() throws Exception {
    long id = createCaptured(MERCHANT_A, 12_000);
    String message = "{\"transactionId\": " + id + ", \"amount\": 120.00}";

    listener.onSettlement(message);
    listener.onSettlement(message);

    JsonNode settled = fetch(MERCHANT_A, id);
    assertThat(settled.get("settledAmount").asLong()).isEqualTo(12_000);
    assertThat(settled.get("status").asText()).isEqualTo("SETTLED");
  }

  @Test
  void aSettlementForAVoidedTransactionIsRejected() throws Exception {
    long id = create(MERCHANT_A, 4_999);
    send(post(URL + "/" + id + "/void"), MERCHANT_A).andExpect(status().isOk());

    assertThatThrownBy(() -> listener.onSettlement("{\"transactionId\": " + id + ", \"amount\": 49.99}"))
        .isInstanceOf(InvalidTransactionStateException.class);

    JsonNode voided = fetch(MERCHANT_A, id);
    assertThat(voided.get("status").asText()).isEqualTo("VOIDED");
    assertThat(voided.get("settledAmount").asLong()).isZero();
  }

  @Test
  void aSecondSettlementWithAnotherAmountIsRejected() throws Exception {
    long id = createCaptured(MERCHANT_A, 12_000);
    listener.onSettlement("{\"transactionId\": " + id + ", \"amount\": 120.00}");

    assertThatThrownBy(() -> listener.onSettlement("{\"transactionId\": " + id + ", \"amount\": 100.00}"))
        .isInstanceOf(InvalidTransactionStateException.class);
    assertThat(fetch(MERCHANT_A, id).get("settledAmount").asLong()).isEqualTo(12_000);
  }

  @Test
  void aSettlementCanFollowAPartialRefund() throws Exception {
    long id = createCaptured(MERCHANT_A, 12_000);
    refund(MERCHANT_A, id, 2_000, null).andExpect(status().isCreated());

    listener.onSettlement("{\"transactionId\": " + id + ", \"amount\": 120.00}");

    JsonNode body = fetch(MERCHANT_A, id);
    assertThat(body.get("settledAmount").asLong()).isEqualTo(12_000);
    assertThat(body.get("status").asText()).isEqualTo("PARTIALLY_REFUNDED");
  }

  @Test
  void badMessagesAreThrownNotSwallowed() throws Exception {
    long id = createCaptured(MERCHANT_A, 12_000);

    assertThatThrownBy(() -> listener.onSettlement("not json")).isInstanceOf(SettlementRejectedException.class);
    assertThatThrownBy(() -> listener.onSettlement("{\"transactionId\": " + id + "}"))
        .isInstanceOf(SettlementRejectedException.class);
    assertThatThrownBy(() -> listener.onSettlement("{\"transactionId\": " + id + ", \"amount\": 120.001}"))
        .isInstanceOf(InvalidAmountException.class);
    assertThatThrownBy(() -> listener.onSettlement("{\"transactionId\": " + id + ", \"amount\": 999.00}"))
        .isInstanceOf(InvalidAmountException.class);
    assertThat(fetch(MERCHANT_A, id).get("settledAmount").asLong()).isZero();
  }

  @Test
  void aSettlementForAnUnknownTransactionIsThrownSoItCanBeRetried() {
    assertThatThrownBy(() -> listener.onSettlement("{\"transactionId\": 99999999, \"amount\": 1.00}"))
        .isInstanceOf(TransactionNotFoundException.class);
  }
}
