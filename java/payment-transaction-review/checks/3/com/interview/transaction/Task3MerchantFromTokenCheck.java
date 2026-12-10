package com.interview.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Task 3: Take the Merchant From the Token. Run with: ./gradlew test -Pcheck=3
 *
 * <p>Seed rows 1 to 3 belong to merchant-a, 4 and 5 to merchant-b; both merchants have a reference
 * "order-1001" (rows 1 and 4).
 */
class Task3MerchantFromTokenCheck extends CheckApi {

  @Test
  void everyRouteNeedsAToken() throws Exception {
    assertThat(mvc.perform(get(URL + "/1")).andReturn().getResponse().getStatus()).isEqualTo(401);
    assertThat(mvc.perform(get(URL).param("merchantId", "merchant-a")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    assertThat(mvc.perform(get(URL + "/search").param("reference", "order")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    assertThat(mvc.perform(get(URL + "/4/void")).andReturn().getResponse().getStatus()).isEqualTo(401);
    assertThat(mvc.perform(post(URL + "/create").contentType(MediaType.APPLICATION_JSON)
        .content(createBody(reference(), 100))).andReturn().getResponse().getStatus()).isEqualTo(401);
    assertThat(mvc.perform(post(URL + "/3/refund").param("amount", "1").contentType(MediaType.APPLICATION_JSON)
        .content("{\"amount\": 1}")).andReturn().getResponse().getStatus()).isEqualTo(401);
  }

  @Test
  void aTokenWithAWrongSignatureIsRejected() throws Exception {
    String forged = CheckTokens.sign(
        "{\"iss\":\"practice-idp\",\"merchant_id\":\"merchant-a\",\"scope\":\"transactions:read\"}",
        "not-the-real-secret-not-the-real-secret");
    assertThat(status(send(get(URL + "/1"), forged))).isEqualTo(401);
  }

  @Test
  void aTokenWithoutAMerchantIsRejected() throws Exception {
    String noMerchant = CheckTokens.sign(
        "{\"iss\":\"practice-idp\",\"sub\":\"someone\",\"scope\":\"transactions:read\"}", CheckTokens.SECRET);
    assertThat(status(send(get(URL + "/1"), noMerchant))).isIn(401, 403);
  }

  @Test
  void merchantBAsksForMerchantAsTransactionAndGets404() throws Exception {
    assertThat(status(send(get(URL + "/3"), MERCHANT_B))).isEqualTo(404);
    assertThat(status(send(get(URL + "/3"), MERCHANT_A))).isEqualTo(200);
  }

  @Test
  void merchantBCannotRefundCaptureOrVoidMerchantAsTransactions() throws Exception {
    assertThat(status(refundEitherWay(MERCHANT_B, 3, 20))).isEqualTo(404);
    assertThat(status(send(post(URL + "/1/capture"), MERCHANT_B))).isEqualTo(404);
    assertThat(status(send(post(URL + "/1/void"), MERCHANT_B))).isEqualTo(404);

    assertThat(fetch(MERCHANT_A, 3).get("refundedAmount").asDouble()).isZero();
    assertThat(fetch(MERCHANT_A, 1).get("status").asText()).isEqualTo("AUTHORIZED");
  }

  @Test
  void theListIsTheCallersOwnWhateverMerchantIdIsSent() throws Exception {
    MvcResult result = send(get(URL).param("merchantId", "merchant-b"), MERCHANT_A).andReturn();

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(ids(result)).contains(1L, 2L, 3L).doesNotContain(4L, 5L);
  }

  @Test
  void searchOnlyFindsTheCallersTransactions() throws Exception {
    MvcResult result = send(get(URL + "/search").param("reference", "order-1001"), MERCHANT_A).andReturn();

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(ids(result)).containsExactly(1L);
  }

  @Test
  void searchIsNotInjectable() throws Exception {
    MvcResult result = send(get(URL + "/search").param("reference", "' OR '1'='1"), MERCHANT_A).andReturn();

    int status = result.getResponse().getStatus();
    assertThat(status).as("200 with nothing found, or a 400").isIn(200, 400);
    if (status == 200) {
      assertThat(ids(result)).isEmpty();
    }
  }

  @Test
  void aReadOnlyTokenCanReadButNotWrite() throws Exception {
    assertThat(status(send(get(URL + "/4"), MERCHANT_B_READ_ONLY))).isEqualTo(200);

    assertThat(status(refundEitherWay(MERCHANT_B_READ_ONLY, 4, 20))).isEqualTo(403);
    assertThat(status(send(post(URL + "/5/capture"), MERCHANT_B_READ_ONLY))).isEqualTo(403);
    assertThat(status(send(post(URL + "/5/void"), MERCHANT_B_READ_ONLY))).isEqualTo(403);
    assertThat(status(postJson(URL + "/create", MERCHANT_B_READ_ONLY, createBody(reference(), 100)))).isEqualTo(403);

    assertThat(fetch(MERCHANT_B, 4).get("refundedAmount").asDouble()).isZero();
    assertThat(fetch(MERCHANT_B, 5).get("status").asText()).isEqualTo("AUTHORIZED");
  }

  @Test
  void aWriteOnlyTokenCannotRead() throws Exception {
    assertThat(status(send(get(URL + "/4"), CheckTokens.token("merchant-b", "transactions:write")))).isEqualTo(403);
  }

  @Test
  void voidIsAPostAndAGetChangesNothing() throws Exception {
    long id = create(MERCHANT_A, 1000);

    send(get(URL + "/" + id + "/void"), MERCHANT_A);
    assertThat(fetch(MERCHANT_A, id).get("status").asText()).isEqualTo("AUTHORIZED");

    assertThat(status(send(post(URL + "/" + id + "/void"), MERCHANT_A))).isBetween(200, 299);
    assertThat(fetch(MERCHANT_A, id).get("status").asText()).isEqualTo("VOIDED");
  }

  @Test
  void theSameReferenceFromTwoMerchantsIsTwoTransactions() throws Exception {
    String reference = reference();
    MvcResult first = postJson(URL + "/create", MERCHANT_A, createBody(reference, 1000)).andReturn();
    MvcResult second = postJson(URL + "/create", MERCHANT_B, createBody(reference, 1000)).andReturn();
    assertThat(first.getResponse().getStatus()).isBetween(200, 299);
    assertThat(second.getResponse().getStatus()).isBetween(200, 299);

    long idA = json(first).get("id").asLong();
    long idB = json(second).get("id").asLong();
    assertThat(idB).as("merchant B must not get merchant A's transaction back").isNotEqualTo(idA);
    assertThat(status(send(get(URL + "/" + idA), MERCHANT_B))).isEqualTo(404);
  }
}
