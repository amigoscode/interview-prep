package com.interview.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.interview.transaction.messaging.SettlementListener;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Task 6: Make the Events Reliable. Run with: ./gradlew test -Pcheck=6
 *
 * <p>Calls SettlementListener.onSettlement(String) directly, as Kafka would, with the acquirer's message
 * {"transactionId": 1, "amount": 49.99}. No broker needed.
 */
class Task6ReliableEventsCheck extends CheckApi {

  @Autowired
  SettlementListener listener;

  @Test
  void aRedeliveredSettlementIsAppliedOnce() throws Exception {
    long id = createCaptured(MERCHANT_A, 12_000);
    String message = "{\"transactionId\": " + id + ", \"amount\": 120.00}";

    listener.onSettlement(message);
    double once = fetch(MERCHANT_A, id).get("settledAmount").asDouble();
    listener.onSettlement(message);
    JsonNode twice = fetch(MERCHANT_A, id);

    assertThat(once).isPositive();
    assertThat(twice.get("settledAmount").asDouble()).as("settled amount after a redelivery").isEqualTo(once);
  }

  @Test
  void aSettlementForAVoidedTransactionChangesNothing() throws Exception {
    long id = create(MERCHANT_A, 4_999);
    assertThat(status(send(post(URL + "/" + id + "/void"), MERCHANT_A))).isBetween(200, 299);

    try {
      listener.onSettlement("{\"transactionId\": " + id + ", \"amount\": 49.99}");
    } catch (RuntimeException rejected) {
      // rejecting it (to the dead letter topic) is fine too
    }

    JsonNode voided = fetch(MERCHANT_A, id);
    assertThat(voided.get("status").asText()).isEqualTo("VOIDED");
    assertThat(voided.get("settledAmount").asDouble()).isZero();
  }

  @Test
  void anUnreadableMessageIsThrownNotSwallowed() {
    assertThatThrownBy(() -> listener.onSettlement("not json")).isInstanceOf(Exception.class);
    assertThatThrownBy(() -> listener.onSettlement("{\"transactionId\": 3}")).isInstanceOf(Exception.class);
  }

  @Test
  void aSettlementForAnUnknownTransactionIsThrownSoItCanBeRetried() {
    assertThatThrownBy(() -> listener.onSettlement("{\"transactionId\": 99999999, \"amount\": 1.00}"))
        .isInstanceOf(Exception.class);
  }
}
