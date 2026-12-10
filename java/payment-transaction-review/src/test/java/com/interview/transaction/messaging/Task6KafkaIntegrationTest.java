package com.interview.transaction.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interview.transaction.TestTokens;
import com.interview.transaction.repository.TransactionRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/** Task 6 end to end against an embedded broker: outbox relay, settlement redelivery, dead letter topic. */
@SpringBootTest(properties = {
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
    "spring.datasource.url=jdbc:h2:mem:kafka-it;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
    "app.outbox.relay.interval-ms=100",
    "app.kafka.retry.interval-ms=50",
    "app.kafka.retry.attempts=2"})
@EmbeddedKafka(partitions = 1, topics = {"transaction-events", "settlements", "settlements.DLT"})
@AutoConfigureMockMvc
class Task6KafkaIntegrationTest {

  private static final String MERCHANT_A = TestTokens.token("merchant-a", "transactions:read", "transactions:write");

  @Autowired
  MockMvc mvc;

  @Autowired
  ObjectMapper objectMapper;

  @Autowired
  EmbeddedKafkaBroker broker;

  @Autowired
  KafkaTemplate<String, String> kafkaTemplate;

  @Autowired
  TransactionRepository transactions;

  Consumer<String, String> consumer;

  @BeforeEach
  void subscribe() {
    Map<String, Object> props = KafkaTestUtils.consumerProps("test-" + UUID.randomUUID(), "false", broker);
    props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
    props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
    consumer = new DefaultKafkaConsumerFactory<String, String>(props).createConsumer();
    broker.consumeFromEmbeddedTopics(consumer, "transaction-events", "settlements.DLT");
  }

  @AfterEach
  void close() {
    consumer.close();
  }

  @Test
  void theRelayPublishesTheOutboxToKafkaKeyedByTransactionId() throws Exception {
    long id = createCaptured(10_000);

    List<ConsumerRecord<String, String>> mine = new ArrayList<>();
    await().atMost(Duration.ofSeconds(20)).until(() -> {
      KafkaTestUtils.getRecords(consumer, Duration.ofMillis(200)).records("transaction-events")
          .forEach(r -> {
            if (r.key().equals(String.valueOf(id))) {
              mine.add(r);
            }
          });
      return mine.size() == 2;
    });

    assertThat(mine).extracting(r -> objectMapper.readTree(r.value()).get("type").asText())
        .containsExactly("TRANSACTION_AUTHORIZED", "TRANSACTION_CAPTURED");
    assertThat(mine).allSatisfy(r -> assertThat(r.value()).doesNotContain("4242424242424242").doesNotContain("cvv"));
  }

  @Test
  void aSettlementSentTwiceIsAppliedOnce() throws Exception {
    long id = createCaptured(12_000);
    String message = "{\"transactionId\": " + id + ", \"amount\": 120.00}";

    kafkaTemplate.send("settlements", String.valueOf(id), message).get();
    kafkaTemplate.send("settlements", String.valueOf(id), message).get();

    await().atMost(Duration.ofSeconds(20))
        .until(() -> transactions.findById(id).orElseThrow().getSettledAmount() == 12_000);
    Thread.sleep(500); // let the second delivery be processed too
    assertThat(transactions.findById(id).orElseThrow().getSettledAmount()).isEqualTo(12_000);
  }

  @Test
  void unprocessableSettlementsEndOnTheDeadLetterTopic() throws Exception {
    String garbage = "garbage-" + UUID.randomUUID();
    String unknown = "{\"transactionId\": 987654321, \"amount\": 1.00, \"n\": \"" + UUID.randomUUID() + "\"}";
    kafkaTemplate.send("settlements", garbage).get();
    kafkaTemplate.send("settlements", unknown).get();

    List<ConsumerRecord<String, String>> dead = new ArrayList<>();
    await().atMost(Duration.ofSeconds(30)).until(() -> {
      KafkaTestUtils.getRecords(consumer, Duration.ofMillis(200)).records("settlements.DLT").forEach(dead::add);
      return dead.stream().map(ConsumerRecord::value).toList().containsAll(List.of(garbage, unknown));
    });

    ConsumerRecord<String, String> deadGarbage = dead.stream().filter(r -> r.value().equals(garbage)).findFirst().orElseThrow();
    Header reason = deadGarbage.headers().lastHeader(KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN);
    assertThat(new String(reason.value())).isEqualTo(SettlementRejectedException.class.getName());
  }

  private long createCaptured(long amount) throws Exception {
    String body = """
        {"reference": "it-%s", "amount": %d, "currency": "EUR",
         "cardNumber": "4242424242424242", "cardHolder": "Test Holder", "cvv": "737"}
        """.formatted(UUID.randomUUID(), amount);
    String created = mvc.perform(post("/api/v1/transactions/create").header("Authorization", "Bearer " + MERCHANT_A)
            .contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    JsonNode node = objectMapper.readTree(created);
    long id = node.get("id").asLong();
    mvc.perform(post("/api/v1/transactions/" + id + "/capture").header("Authorization", "Bearer " + MERCHANT_A))
        .andExpect(status().isOk());
    return id;
  }
}
