package com.interview.transaction.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.interview.transaction.ApiTestSupport;
import com.interview.transaction.domain.Transaction;
import com.interview.transaction.repository.OutboxEventRepository;
import com.interview.transaction.repository.RefundRepository;
import com.interview.transaction.repository.TransactionRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

/** Task 5: make refund safe. Amounts in minor units. */
class Task5SafeRefundTest extends ApiTestSupport {

  @Autowired
  TransactionRepository transactionRepository;

  @Autowired
  RefundRepository refundRepository;

  @Autowired
  TransactionTemplate transactionTemplate;

  @Autowired
  OutboxEventRepository outbox;

  @Test
  void aPartialRefundThenTheRest() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);

    refund(MERCHANT_A, id, 2_500, null)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").isNumber())
        .andExpect(jsonPath("$.transactionId").value(id))
        .andExpect(jsonPath("$.amount").value(2_500));
    JsonNode partly = fetch(MERCHANT_A, id);
    assertThat(partly.get("refundedAmount").asLong()).isEqualTo(2_500);
    assertThat(partly.get("status").asText()).isEqualTo("PARTIALLY_REFUNDED");

    refund(MERCHANT_A, id, 7_500, null).andExpect(status().isCreated());
    JsonNode fully = fetch(MERCHANT_A, id);
    assertThat(fully.get("refundedAmount").asLong()).isEqualTo(10_000);
    assertThat(fully.get("status").asText()).isEqualTo("REFUNDED");

    refund(MERCHANT_A, id, 1, null).andExpect(status().isConflict());
  }

  @Test
  void aNegativeOrZeroRefundIsRejectedAndChangesNothing() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);

    refund(MERCHANT_A, id, -500, null).andExpect(status().isBadRequest());
    refund(MERCHANT_A, id, 0, null).andExpect(status().isBadRequest());
    send(post(URL + "/" + id + "/refund").contentType(MediaType.APPLICATION_JSON).content("{}"), MERCHANT_A)
        .andExpect(status().isBadRequest());
    send(post(URL + "/" + id + "/refund").contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 1.5}"),
        MERCHANT_A).andExpect(status().isBadRequest());

    assertThat(fetch(MERCHANT_A, id).get("refundedAmount").asLong()).isZero();
  }

  @Test
  void refundsCannotAddUpToMoreThanWasCaptured() throws Exception {
    long id = createCaptured(MERCHANT_A, 30);

    refund(MERCHANT_A, id, 10, null).andExpect(status().isCreated());
    refund(MERCHANT_A, id, 20, null).andExpect(status().isCreated()); // 0.10 + 0.20 is exactly 0.30
    refund(MERCHANT_A, id, 1, null).andExpect(status().isConflict());

    long id2 = createCaptured(MERCHANT_A, 10_000);
    refund(MERCHANT_A, id2, 6_000, null).andExpect(status().isCreated());
    refund(MERCHANT_A, id2, 4_001, null).andExpect(status().isUnprocessableEntity());
    assertThat(fetch(MERCHANT_A, id2).get("refundedAmount").asLong()).isEqualTo(6_000);
  }

  @Test
  void onlyTheOwnerCanRefund() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);

    refund(MERCHANT_B, id, 1_000, null).andExpect(status().isNotFound());
    assertThat(fetch(MERCHANT_A, id).get("refundedAmount").asLong()).isZero();
  }

  @Test
  void aReplayedIdempotencyKeyReturnsTheFirstRefund() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);
    String key = UUID.randomUUID().toString();

    MvcResult first = refund(MERCHANT_A, id, 3_000, key).andExpect(status().isCreated()).andReturn();
    MvcResult replay = refund(MERCHANT_A, id, 3_000, key)
        .andExpect(status().isOk())
        .andExpect(header().string("Idempotent-Replayed", "true"))
        .andReturn();

    assertThat(json(replay).get("id")).isEqualTo(json(first).get("id"));
    assertThat(fetch(MERCHANT_A, id).get("refundedAmount").asLong()).isEqualTo(3_000);
  }

  @Test
  void aKeyReusedForADifferentRefundIsA409() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);
    long other = createCaptured(MERCHANT_A, 10_000);
    String key = UUID.randomUUID().toString();
    refund(MERCHANT_A, id, 3_000, key).andExpect(status().isCreated());

    refund(MERCHANT_A, id, 4_000, key).andExpect(status().isConflict());
    refund(MERCHANT_A, other, 3_000, key).andExpect(status().isConflict());

    assertThat(fetch(MERCHANT_A, id).get("refundedAmount").asLong()).isEqualTo(3_000);
    assertThat(fetch(MERCHANT_A, other).get("refundedAmount").asLong()).isZero();
  }

  @Test
  void keysAreScopedToTheMerchant() throws Exception {
    long ofA = createCaptured(MERCHANT_A, 10_000);
    long ofB = createCaptured(MERCHANT_B, 10_000);
    String key = UUID.randomUUID().toString();

    refund(MERCHANT_A, ofA, 1_000, key).andExpect(status().isCreated());
    refund(MERCHANT_B, ofB, 1_000, key).andExpect(status().isCreated());
  }

  @Test
  void twoRefundsOf80On100AtOnceExactlyOneSucceeds() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int round = 0; round < 15; round++) {
        long id = createCaptured(MERCHANT_A, 100);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> refund80 = () -> {
          start.await();
          return refund(MERCHANT_A, id, 80, null).andReturn().getResponse().getStatus();
        };
        List<Future<Integer>> results = List.of(pool.submit(refund80), pool.submit(refund80));
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
          statuses.add(result.get());
        }

        assertThat(statuses).as("round %d", round).containsOnlyOnce(201);
        assertThat(statuses).as("round %d", round).allMatch(s -> s == 201 || s == 409 || s == 422);
        assertThat(fetch(MERCHANT_A, id).get("refundedAmount").asLong()).isEqualTo(80);
        assertThat(refundRepository.findAll().stream().filter(r -> r.getTransactionId() == id)).hasSize(1);
        assertThat(outbox.findByMessageKeyOrderByIdAsc(String.valueOf(id)))
            .as("round %d: one REFUND_CREATED event, none from the refund that lost", round)
            .filteredOn(e -> e.getEventType().equals("REFUND_CREATED")).hasSize(1);
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void aStaleCopyOfTheTransactionCannotBeSaved() throws Exception {
    long id = createCaptured(MERCHANT_A, 100);
    Transaction stale = transactionTemplate.execute(s -> transactionRepository.findById(id).orElseThrow());
    transactionTemplate.executeWithoutResult(s -> transactionRepository.findById(id).orElseThrow().refund(80));

    stale.refund(80);

    assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(s -> transactionRepository.save(stale)))
        .isInstanceOf(OptimisticLockingFailureException.class);
    assertThat(fetch(MERCHANT_A, id).get("refundedAmount").asLong()).isEqualTo(80);
  }
}
