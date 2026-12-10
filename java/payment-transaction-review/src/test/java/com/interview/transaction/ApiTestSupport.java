package com.interview.transaction;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * The whole app over MockMvc, no port and no broker: the listener container does not start and the
 * outbox relay is off. Every test that changes data creates its own transactions; the seed rows from
 * V2 (1 to 3 merchant-a, 4 and 5 merchant-b) are only read.
 */
@SpringBootTest(properties = {
    "spring.kafka.listener.auto-startup=false",
    "app.outbox.relay.enabled=false",
    "spring.kafka.bootstrap-servers=localhost:1",
    "spring.kafka.producer.properties.max.block.ms=200"})
@AutoConfigureMockMvc
public abstract class ApiTestSupport {

  public static final String URL = "/api/v1/transactions";
  public static final String MERCHANT_A = TestTokens.token("merchant-a", "transactions:read", "transactions:write");
  public static final String MERCHANT_B = TestTokens.token("merchant-b", "transactions:read", "transactions:write");
  public static final String MERCHANT_B_READ_ONLY = TestTokens.token("merchant-b", "transactions:read");
  public static final String CARD_NUMBER = "4242424242424242";
  public static final String CVV = "737";

  @Autowired
  protected MockMvc mvc;

  @Autowired
  protected ObjectMapper objectMapper;

  protected static String reference() {
    return "ref-" + UUID.randomUUID();
  }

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
    MvcResult result = postJson(URL + "/create", token, createBody(reference(), amount))
        .andExpect(status().isCreated()).andReturn();
    return json(result).get("id").asLong();
  }

  protected long createCaptured(String token, long amount) throws Exception {
    long id = create(token, amount);
    send(post(URL + "/" + id + "/capture"), token).andExpect(status().isOk());
    return id;
  }

  protected JsonNode fetch(String token, long id) throws Exception {
    return json(send(get(URL + "/" + id), token).andExpect(status().isOk()).andReturn());
  }

  protected ResultActions refund(String token, long id, long amount, String idempotencyKey) throws Exception {
    MockHttpServletRequestBuilder request = post(URL + "/" + id + "/refund")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"amount\": " + amount + ", \"reason\": \"customer request\"}");
    if (idempotencyKey != null) {
      request.header("Idempotency-Key", idempotencyKey);
    }
    return send(request, token);
  }

  protected JsonNode json(MvcResult result) throws Exception {
    return objectMapper.readTree(result.getResponse().getContentAsString());
  }

  protected List<Long> ids(MvcResult result) throws Exception {
    List<Long> ids = new ArrayList<>();
    json(result).forEach(node -> ids.add(node.get("id").asLong()));
    return ids;
  }
}
