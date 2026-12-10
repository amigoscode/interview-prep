package com.interview.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Task 2: Fix the Status Filter and the Error Responses. Run with: ./gradlew test -Pcheck=2
 *
 * <p>Seed rows of merchant-a: 1 AUTHORIZED, 2 and 3 CAPTURED. The list is called with merchantId as well,
 * so the check works before Task 3 (which ignores it) and after.
 */
class Task2StatusFilterAndErrorsCheck extends CheckApi {

  @Test
  void statusFilterReturnsTheTransactionsInThatStatus() throws Exception {
    MvcResult result = send(get(URL).param("merchantId", "merchant-a").param("status", "CAPTURED"), MERCHANT_A)
        .andReturn();

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(ids(result)).contains(2L, 3L).doesNotContain(1L);
    json(result).forEach(t -> assertThat(t.get("status").asText()).isEqualTo("CAPTURED"));
  }

  @Test
  void statusFilterWorksForEveryStatus() throws Exception {
    MvcResult result = send(get(URL).param("merchantId", "merchant-a").param("status", "AUTHORIZED"), MERCHANT_A)
        .andReturn();

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(ids(result)).contains(1L).doesNotContain(2L, 3L);
  }

  @Test
  void withoutAStatusTheListHasEveryStatusNewestFirst() throws Exception {
    MvcResult result = send(get(URL).param("merchantId", "merchant-a"), MERCHANT_A).andReturn();

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    List<Long> ids = ids(result);
    assertThat(ids).contains(1L, 2L, 3L);
    assertThat(ids.indexOf(3L)).isLessThan(ids.indexOf(2L));
    assertThat(ids.indexOf(2L)).isLessThan(ids.indexOf(1L));
  }

  @Test
  void anUnknownStatusIsA400() throws Exception {
    MvcResult result = send(get(URL).param("merchantId", "merchant-a").param("status", "SHIPPED"), MERCHANT_A)
        .andReturn();

    assertThat(result.getResponse().getStatus()).isEqualTo(400);
    assertJsonBody(result);
  }

  @Test
  void aMissingTransactionIsA404WithAJsonBody() throws Exception {
    MvcResult result = send(get(URL + "/999999"), MERCHANT_A).andReturn();

    assertThat(result.getResponse().getStatus()).isEqualTo(404);
    assertJsonBody(result);
  }

  @Test
  void aNonNumericIdIsA400() throws Exception {
    assertThat(status(send(get(URL + "/abc"), MERCHANT_A))).isEqualTo(400);
  }

  @Test
  void aRefundAboveTheCapturedAmountIsA4xxWithAJsonBody() throws Exception {
    MvcResult result = refundEitherWay(MERCHANT_A, 2, 100_000).andReturn();

    assertThat(result.getResponse().getStatus()).isIn(400, 409, 422);
    assertJsonBody(result);
    assertThat(fetch(MERCHANT_A, 2).get("refundedAmount").asDouble()).isZero();
  }

  @Test
  void aRefundOfAnUncapturedTransactionIsA4xxWithAJsonBody() throws Exception {
    MvcResult result = refundEitherWay(MERCHANT_A, 1, 1).andReturn();

    assertThat(result.getResponse().getStatus()).isIn(400, 409, 422);
    assertJsonBody(result);
  }

  @Test
  void malformedJsonIsA400NotA500() throws Exception {
    MvcResult result = send(post(URL + "/create").contentType(MediaType.APPLICATION_JSON).content("{not json"),
        MERCHANT_A).andReturn();

    assertThat(result.getResponse().getStatus()).isEqualTo(400);
  }
}
