package com.interview.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Task 5: Make Refund Safe. Run with: ./gradlew test -Pcheck=5
 *
 * <p>Refunds are POST /{id}/refund with {"amount": ..., "reason": ...} and an optional Idempotency-Key
 * header. The amounts here are whole numbers, so they mean the same in minor units or in decimals.
 */
class Task5SafeRefundCheck extends CheckApi {

  private long refundedAmount(String token, long id) throws Exception {
    return fetch(token, id).get("refundedAmount").asLong();
  }

  @Test
  void aPartialRefundThenTheRest() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);

    MvcResult partial = refund(MERCHANT_A, id, 2_500, null).andReturn();
    assertThat(partial.getResponse().getStatus()).isBetween(200, 299);
    assertThat(json(partial).get("id")).as("the refund's id").isNotNull();
    JsonNode partly = fetch(MERCHANT_A, id);
    assertThat(partly.get("refundedAmount").asLong()).isEqualTo(2_500);
    assertThat(partly.get("status").asText()).as("a partial refund is not a full one").isNotEqualTo("REFUNDED");

    assertThat(status(refund(MERCHANT_A, id, 7_500, null))).isBetween(200, 299);
    JsonNode fully = fetch(MERCHANT_A, id);
    assertThat(fully.get("refundedAmount").asLong()).isEqualTo(10_000);
    assertThat(fully.get("status").asText()).isEqualTo("REFUNDED");

    assertThat(status(refund(MERCHANT_A, id, 1, null))).isIn(400, 409, 422);
  }

  @Test
  void aNegativeOrZeroRefundIsRejectedAndChangesNothing() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);

    assertThat(status(refund(MERCHANT_A, id, -500, null))).isIn(400, 422);
    assertThat(status(refund(MERCHANT_A, id, 0, null))).isIn(400, 422);
    assertThat(status(send(post(URL + "/" + id + "/refund").contentType(MediaType.APPLICATION_JSON).content("{}"),
        MERCHANT_A))).as("no amount").isIn(400, 422);

    assertThat(refundedAmount(MERCHANT_A, id)).isZero();
  }

  @Test
  void refundsCannotAddUpToMoreThanWasCaptured() throws Exception {
    long id = createCaptured(MERCHANT_A, 30);
    assertThat(status(refund(MERCHANT_A, id, 10, null))).isBetween(200, 299);
    assertThat(status(refund(MERCHANT_A, id, 20, null))).as("10 + 20 is exactly 30").isBetween(200, 299);
    assertThat(status(refund(MERCHANT_A, id, 1, null))).isIn(400, 409, 422);

    long id2 = createCaptured(MERCHANT_A, 10_000);
    assertThat(status(refund(MERCHANT_A, id2, 6_000, null))).isBetween(200, 299);
    assertThat(status(refund(MERCHANT_A, id2, 4_001, null))).isIn(400, 409, 422);
    assertThat(refundedAmount(MERCHANT_A, id2)).isEqualTo(6_000);
  }

  @Test
  void onlyTheOwnerCanRefund() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);

    assertThat(status(refund(MERCHANT_B, id, 1_000, null))).isEqualTo(404);
    assertThat(refundedAmount(MERCHANT_A, id)).isZero();
  }

  @Test
  void aReplayedIdempotencyKeyReturnsTheFirstRefund() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);
    String key = UUID.randomUUID().toString();

    MvcResult first = refund(MERCHANT_A, id, 3_000, key).andReturn();
    MvcResult replay = refund(MERCHANT_A, id, 3_000, key).andReturn();

    assertThat(first.getResponse().getStatus()).isBetween(200, 299);
    assertThat(replay.getResponse().getStatus()).isBetween(200, 299);
    assertThat(json(replay).get("id")).isEqualTo(json(first).get("id"));
    assertThat(refundedAmount(MERCHANT_A, id)).isEqualTo(3_000);
  }

  @Test
  void aKeyReusedWithADifferentAmountIsRejected() throws Exception {
    long id = createCaptured(MERCHANT_A, 10_000);
    String key = UUID.randomUUID().toString();
    assertThat(status(refund(MERCHANT_A, id, 3_000, key))).isBetween(200, 299);

    assertThat(status(refund(MERCHANT_A, id, 4_000, key))).isBetween(400, 499);
    assertThat(refundedAmount(MERCHANT_A, id)).isEqualTo(3_000);
  }

  @Test
  void keysAreScopedToTheMerchant() throws Exception {
    long ofA = createCaptured(MERCHANT_A, 10_000);
    long ofB = createCaptured(MERCHANT_B, 10_000);
    String key = UUID.randomUUID().toString();

    assertThat(status(refund(MERCHANT_A, ofA, 1_000, key))).isBetween(200, 299);
    assertThat(status(refund(MERCHANT_B, ofB, 1_000, key))).isBetween(200, 299);
    assertThat(refundedAmount(MERCHANT_B, ofB)).isEqualTo(1_000);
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
          return status(refund(MERCHANT_A, id, 80, null));
        };
        List<Future<Integer>> results = List.of(pool.submit(refund80), pool.submit(refund80));
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
          statuses.add(result.get());
        }

        assertThat(statuses.stream().filter(s -> s / 100 == 2)).as("round %d: %s", round, statuses).hasSize(1);
        assertThat(statuses).as("round %d: the other is a 4xx", round).allMatch(s -> s / 100 == 2 || s / 100 == 4);
        assertThat(refundedAmount(MERCHANT_A, id)).as("round %d", round).isEqualTo(80);
      }
    } finally {
      pool.shutdownNow();
    }
  }
}
