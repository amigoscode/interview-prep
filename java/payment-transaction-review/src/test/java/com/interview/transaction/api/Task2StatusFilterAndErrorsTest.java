package com.interview.transaction.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.interview.transaction.ApiTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/** Task 2: fix the status filter and the error responses. Seed rows: 1 AUTHORIZED, 2 and 3 CAPTURED (merchant-a). */
class Task2StatusFilterAndErrorsTest extends ApiTestSupport {

  @Test
  void statusFilterReturnsTheTransactionsInThatStatus() throws Exception {
    MvcResult result = send(get(URL).param("status", "CAPTURED"), MERCHANT_A)
        .andExpect(status().isOk()).andReturn();

    assertThat(ids(result)).contains(2L, 3L).doesNotContain(1L);
    json(result).forEach(t -> assertThat(t.get("status").asText()).isEqualTo("CAPTURED"));
  }

  @Test
  void statusFilterWorksForEveryStatus() throws Exception {
    MvcResult result = send(get(URL).param("status", "AUTHORIZED"), MERCHANT_A)
        .andExpect(status().isOk()).andReturn();

    assertThat(ids(result)).contains(1L).doesNotContain(2L, 3L);
  }

  @Test
  void withoutAStatusTheListHasEveryStatusNewestFirst() throws Exception {
    MvcResult result = send(get(URL), MERCHANT_A).andExpect(status().isOk()).andReturn();

    List<Long> ids = ids(result);
    assertThat(ids).contains(1L, 2L, 3L);
    assertThat(ids.indexOf(3L)).isLessThan(ids.indexOf(2L));
    assertThat(ids.indexOf(2L)).isLessThan(ids.indexOf(1L));
  }

  @Test
  void anUnknownStatusIsA400() throws Exception {
    send(get(URL).param("status", "SHIPPED"), MERCHANT_A)
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
  }

  @Test
  void aMissingTransactionIsA404WithAProblemBody() throws Exception {
    send(get(URL + "/999999"), MERCHANT_A)
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(404))
        .andExpect(jsonPath("$.title").value("Transaction not found"));
  }

  @Test
  void aNonNumericIdIsA400() throws Exception {
    send(get(URL + "/abc"), MERCHANT_A).andExpect(status().isBadRequest());
  }

  @Test
  void aRefundAboveTheCapturedAmountIsA422WithAClearBody() throws Exception {
    MvcResult result = refund(MERCHANT_A, 2, 100_000, null)
        .andExpect(status().isUnprocessableEntity())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andReturn();

    JsonNode body = json(result);
    assertThat(body.get("detail").asText()).contains("exceeds");
    assertThat(fetch(MERCHANT_A, 2).get("refundedAmount").asLong()).isZero();
  }

  @Test
  void aRefundOfAnUncapturedTransactionIsA409() throws Exception {
    refund(MERCHANT_A, 1, 100, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.detail").value("Transaction 1 is AUTHORIZED and cannot be refunded"));
  }

  @Test
  void malformedJsonIsA400NotA500() throws Exception {
    send(post(URL + "/create").contentType(MediaType.APPLICATION_JSON).content("{not json"), MERCHANT_A)
        .andExpect(status().isBadRequest());
  }
}
