package com.interview.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Base for the checks: the whole app over MockMvc, no port, no Kafka broker (the listener container does
 * not start). Checks that change data create their own transactions; the seed rows from V2 (1 to 3 for
 * merchant-a, 4 and 5 for merchant-b) are only read.
 */
@SpringBootTest(properties = {
    "spring.kafka.listener.auto-startup=false",
    "spring.kafka.bootstrap-servers=localhost:1",
    "spring.kafka.producer.properties.max.block.ms=200",
    "app.outbox.relay.enabled=false"})
@AutoConfigureMockMvc
public abstract class CheckApi {

  public static final String URL = "/api/v1/transactions";
  public static final String MERCHANT_A = CheckTokens.token("merchant-a", "transactions:read", "transactions:write");
  public static final String MERCHANT_B = CheckTokens.token("merchant-b", "transactions:read", "transactions:write");
  public static final String MERCHANT_B_READ_ONLY = CheckTokens.token("merchant-b", "transactions:read");
  public static final String CARD_NUMBER = "4242424242424242";
  public static final String CVV = "737";

  @Autowired
  protected MockMvc mvc;

  @Autowired
  protected ObjectMapper objectMapper;

  protected static String reference() {
    return "ref-" + UUID.randomUUID();
  }

  /** A create request. Amounts are whole numbers, so they read the same as minor units or as decimals. */
  protected static String createBody(String reference, long amount) {
    return """
        {"reference": "%s", "amount": %d, "currency": "EUR",
         "cardNumber": "%s", "cardHolder": "Test Holder", "cvv": "%s"}
        """.formatted(reference, amount, CARD_NUMBER, CVV);
  }

  protected ResultActions send(MockHttpServletRequestBuilder request, String token) throws Exception {
    return mvc.perform(request.header("Authorization", "Bearer " + token));
  }

  protected ResultActions postJson(String url, String token, String body) throws Exception {
    return send(post(url).contentType(MediaType.APPLICATION_JSON).content(body), token);
  }

  protected long create(String token, long amount) throws Exception {
    MvcResult result = postJson(URL + "/create", token, createBody(reference(), amount)).andReturn();
    assertThat(result.getResponse().getStatus()).as("create status").isBetween(200, 299);
    return json(result).get("id").asLong();
  }

  /** Creates a transaction and captures all of it with POST /{id}/capture and no amount. */
  protected long createCaptured(String token, long amount) throws Exception {
    long id = create(token, amount);
    int status = send(post(URL + "/" + id + "/capture"), token).andReturn().getResponse().getStatus();
    assertThat(status).as("capture status").isBetween(200, 299);
    return id;
  }

  protected JsonNode fetch(String token, long id) throws Exception {
    MvcResult result = send(get(URL + "/" + id), token).andReturn();
    assertThat(result.getResponse().getStatus()).as("GET " + id + " status").isEqualTo(200);
    return json(result);
  }

  /** The refund from Task 5 on: a JSON body with the amount, and an optional Idempotency-Key header. */
  protected ResultActions refund(String token, long id, long amount, String idempotencyKey) throws Exception {
    MockHttpServletRequestBuilder request = post(URL + "/" + id + "/refund")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"amount\": " + amount + ", \"reason\": \"customer request\"}");
    if (idempotencyKey != null) {
      request.header("Idempotency-Key", idempotencyKey);
    }
    return send(request, token);
  }

  /**
   * A refund that works before and after Task 5: the amount both as the old query parameter and in the
   * new JSON body. Each version of the endpoint reads one and ignores the other.
   */
  protected ResultActions refundEitherWay(String token, long id, long amount) throws Exception {
    return send(post(URL + "/" + id + "/refund").param("amount", String.valueOf(amount))
        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\": " + amount + "}"), token);
  }

  protected static int status(ResultActions actions) {
    return actions.andReturn().getResponse().getStatus();
  }

  protected JsonNode json(MvcResult result) throws Exception {
    return objectMapper.readTree(result.getResponse().getContentAsString());
  }

  protected List<Long> ids(MvcResult result) throws Exception {
    List<Long> ids = new ArrayList<>();
    json(result).forEach(node -> ids.add(node.get("id").asLong()));
    return ids;
  }

  /** A JSON error body: application/json or application/problem+json. */
  protected static void assertJsonBody(MvcResult result) {
    assertThat(result.getResponse().getContentType()).as("error body content type").isNotNull().contains("json");
  }
}
