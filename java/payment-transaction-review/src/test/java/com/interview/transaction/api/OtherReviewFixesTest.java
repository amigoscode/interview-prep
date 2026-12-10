package com.interview.transaction.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.interview.transaction.ApiTestSupport;
import org.junit.jupiter.api.Test;

/**
 * Blocking findings fixed along the way that no task asks for by name: capture and void rules
 * (finding 15), the H2 console (17), the seed data converted to minor units (8).
 */
class OtherReviewFixesTest extends ApiTestSupport {

  @Test
  void captureIsCappedAtTheAuthorisation() throws Exception {
    long id = create(MERCHANT_A, 4_999);

    send(post(URL + "/" + id + "/capture").param("amount", "9999900"), MERCHANT_A)
        .andExpect(status().isUnprocessableEntity());
    send(post(URL + "/" + id + "/capture").param("amount", "-1"), MERCHANT_A)
        .andExpect(status().isUnprocessableEntity());
    send(post(URL + "/" + id + "/capture").param("amount", "4000"), MERCHANT_A)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.capturedAmount").value(4_000))
        .andExpect(jsonPath("$.status").value("CAPTURED"));
    send(post(URL + "/" + id + "/capture"), MERCHANT_A).andExpect(status().isConflict());
  }

  @Test
  void aCapturedTransactionIsRefundedNotVoided() throws Exception {
    long id = createCaptured(MERCHANT_A, 1_000);
    send(post(URL + "/" + id + "/void"), MERCHANT_A).andExpect(status().isConflict());
    assertThat(fetch(MERCHANT_A, id).get("status").asText()).isEqualTo("CAPTURED");
  }

  @Test
  void theH2ConsoleIsNotExposed() throws Exception {
    mvc.perform(get("/h2-console")).andExpect(status().isUnauthorized());
    send(get("/h2-console"), MERCHANT_A).andExpect(status().isNotFound());
  }

  @Test
  void theSeedRowsAreInMinorUnits() throws Exception {
    assertThat(fetch(MERCHANT_A, 1).get("amount").asLong()).isEqualTo(4_999);
    assertThat(fetch(MERCHANT_A, 2).get("capturedAmount").asLong()).isEqualTo(30);
    assertThat(fetch(MERCHANT_B, 5).get("amount").asLong()).as("JPY has no decimals").isEqualTo(15_000);
    assertThat(fetch(MERCHANT_B, 5).get("currency").asText()).isEqualTo("JPY");
    assertThat(fetch(MERCHANT_A, 1).get("cardLast4").asText()).isEqualTo("1111");
  }
}
