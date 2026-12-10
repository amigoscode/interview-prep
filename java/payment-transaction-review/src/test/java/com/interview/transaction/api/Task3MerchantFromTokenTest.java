package com.interview.transaction.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.interview.transaction.ApiTestSupport;
import com.interview.transaction.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Task 3: take the merchant from the token. Seed rows 1 to 3 belong to merchant-a, 4 and 5 to merchant-b;
 * both merchants have a reference "order-1001" (1 and 4).
 */
class Task3MerchantFromTokenTest extends ApiTestSupport {

  @Test
  void everyRouteNeedsAToken() throws Exception {
    mvc.perform(get(URL + "/1")).andExpect(status().isUnauthorized());
    mvc.perform(get(URL).param("merchantId", "merchant-a")).andExpect(status().isUnauthorized());
    mvc.perform(get(URL + "/search").param("reference", "order")).andExpect(status().isUnauthorized());
    mvc.perform(get(URL + "/4/void")).andExpect(status().isUnauthorized());
    mvc.perform(post(URL + "/create").contentType(MediaType.APPLICATION_JSON).content(createBody(reference(), 100)))
        .andExpect(status().isUnauthorized());
    mvc.perform(post(URL + "/3/refund").contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 1}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aTokenWithAWrongSignatureIsRejected() throws Exception {
    String forged = TestTokens.sign(
        "{\"iss\":\"practice-idp\",\"merchant_id\":\"merchant-a\",\"scope\":\"transactions:read\"}",
        "not-the-real-secret-not-the-real-secret");
    send(get(URL + "/1"), forged).andExpect(status().isUnauthorized());
  }

  @Test
  void aTokenWithoutAMerchantIsRejected() throws Exception {
    String noMerchant = TestTokens.sign("{\"iss\":\"practice-idp\",\"sub\":\"someone\",\"scope\":\"transactions:read\"}",
        TestTokens.SECRET);
    send(get(URL + "/1"), noMerchant).andExpect(status().isUnauthorized());
  }

  @Test
  void aTokenFromAnotherIssuerIsRejected() throws Exception {
    String otherIssuer = TestTokens.sign(
        "{\"iss\":\"someone-else\",\"merchant_id\":\"merchant-a\",\"scope\":\"transactions:read\"}", TestTokens.SECRET);
    send(get(URL + "/1"), otherIssuer).andExpect(status().isUnauthorized());
  }

  @Test
  void merchantBAsksForMerchantAsTransactionAndGets404() throws Exception {
    send(get(URL + "/3"), MERCHANT_B).andExpect(status().isNotFound());
    send(get(URL + "/3"), MERCHANT_A).andExpect(status().isOk());
  }

  @Test
  void merchantBCannotRefundCaptureOrVoidMerchantAsTransactions() throws Exception {
    refund(MERCHANT_B, 3, 2000, null).andExpect(status().isNotFound());
    send(post(URL + "/1/capture"), MERCHANT_B).andExpect(status().isNotFound());
    send(post(URL + "/1/void"), MERCHANT_B).andExpect(status().isNotFound());

    assertThat(fetch(MERCHANT_A, 3).get("refundedAmount").asLong()).isZero();
    assertThat(fetch(MERCHANT_A, 1).get("status").asText()).isEqualTo("AUTHORIZED");
  }

  @Test
  void theListIsTheCallersOwnWhateverMerchantIdIsSent() throws Exception {
    MvcResult result = send(get(URL).param("merchantId", "merchant-b"), MERCHANT_A)
        .andExpect(status().isOk()).andReturn();

    assertThat(ids(result)).contains(1L, 2L, 3L).doesNotContain(4L, 5L);
    json(result).forEach(t -> assertThat(t.get("merchantId").asText()).isEqualTo("merchant-a"));
  }

  @Test
  void searchOnlyFindsTheCallersTransactions() throws Exception {
    MvcResult result = send(get(URL + "/search").param("reference", "order-1001"), MERCHANT_A)
        .andExpect(status().isOk()).andReturn();

    assertThat(ids(result)).containsExactly(1L);
  }

  @Test
  void searchIsNotInjectable() throws Exception {
    MvcResult result = send(get(URL + "/search").param("reference", "' OR '1'='1"), MERCHANT_A)
        .andExpect(status().isOk()).andReturn();
    assertThat(ids(result)).isEmpty();

    MvcResult wildcard = send(get(URL + "/search").param("reference", "%"), MERCHANT_A)
        .andExpect(status().isOk()).andReturn();
    assertThat(ids(wildcard)).isEmpty();
  }

  @Test
  void aReadOnlyTokenCanReadButNotWrite() throws Exception {
    send(get(URL + "/4"), MERCHANT_B_READ_ONLY).andExpect(status().isOk());

    refund(MERCHANT_B_READ_ONLY, 4, 2000, null).andExpect(status().isForbidden());
    send(post(URL + "/5/capture"), MERCHANT_B_READ_ONLY).andExpect(status().isForbidden());
    send(post(URL + "/5/void"), MERCHANT_B_READ_ONLY).andExpect(status().isForbidden());
    postJson(URL + "/create", MERCHANT_B_READ_ONLY, createBody(reference(), 100)).andExpect(status().isForbidden());

    assertThat(fetch(MERCHANT_B, 4).get("refundedAmount").asLong()).isZero();
    assertThat(fetch(MERCHANT_B, 5).get("status").asText()).isEqualTo("AUTHORIZED");
  }

  @Test
  void aWriteOnlyTokenCannotRead() throws Exception {
    send(get(URL + "/4"), TestTokens.token("merchant-b", "transactions:write")).andExpect(status().isForbidden());
  }

  @Test
  void voidIsAPostAndAGetChangesNothing() throws Exception {
    long id = create(MERCHANT_A, 1000);

    send(get(URL + "/" + id + "/void"), MERCHANT_A).andExpect(status().isMethodNotAllowed());
    assertThat(fetch(MERCHANT_A, id).get("status").asText()).isEqualTo("AUTHORIZED");

    send(post(URL + "/" + id + "/void"), MERCHANT_A).andExpect(status().isOk());
    assertThat(fetch(MERCHANT_A, id).get("status").asText()).isEqualTo("VOIDED");
  }

  @Test
  void theSameReferenceFromTwoMerchantsIsTwoTransactions() throws Exception {
    String reference = reference();
    MvcResult first = postJson(URL + "/create", MERCHANT_A, createBody(reference, 1000))
        .andExpect(status().isCreated()).andReturn();
    MvcResult second = postJson(URL + "/create", MERCHANT_B, createBody(reference, 1000))
        .andExpect(status().isCreated()).andReturn();

    long idA = json(first).get("id").asLong();
    long idB = json(second).get("id").asLong();
    assertThat(idB).isNotEqualTo(idA);
    assertThat(json(second).get("merchantId").asText()).isEqualTo("merchant-b");
    send(get(URL + "/" + idA), MERCHANT_B).andExpect(status().isNotFound());
  }
}
