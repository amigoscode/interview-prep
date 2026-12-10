package com.interview.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;

/** Task 4: Stop Accepting the Entity as the Request Body. Run with: ./gradlew test -Pcheck=4 */
@ExtendWith(OutputCaptureExtension.class)
class Task4RequestAndResponseRecordsCheck extends CheckApi {

  @Autowired
  JdbcTemplate jdbc;

  @Test
  void createSucceedsAndTheResponseHasNoCardData() throws Exception {
    MvcResult result = postJson(URL + "/create", MERCHANT_A, createBody(reference(), 2550)).andReturn();

    assertThat(result.getResponse().getStatus()).isIn(200, 201);
    JsonNode body = json(result);
    assertThat(body.get("amount").asDouble()).isEqualTo(2550);
    assertThat(body.get("status").asText()).isEqualTo("AUTHORIZED");
    assertThat(body.has("cardNumber")).as("cardNumber in the response").isFalse();
    assertThat(body.has("cvv")).as("cvv in the response").isFalse();
    assertThat(result.getResponse().getContentAsString()).doesNotContain(CARD_NUMBER);
  }

  @Test
  void readsHaveNoCardDataEither() throws Exception {
    long id = create(MERCHANT_A, 1000);
    JsonNode body = fetch(MERCHANT_A, id);

    assertThat(body.has("cardNumber")).isFalse();
    assertThat(body.has("cvv")).isFalse();
    assertThat(body.toString()).doesNotContain(CARD_NUMBER);
  }

  @Test
  void anIdInTheBodyCannotOverwriteAnExistingTransaction() throws Exception {
    long victim = create(MERCHANT_A, 1000);
    String attack = """
        {"id": %d, "merchantId": "merchant-b", "reference": "%s", "amount": 1, "currency": "EUR",
         "status": "CAPTURED", "capturedAmount": 1, "cardNumber": "4000056655665556", "cardHolder": "X", "cvv": "999"}
        """.formatted(victim, reference());

    MvcResult result = postJson(URL + "/create", MERCHANT_B, attack).andReturn();

    if (result.getResponse().getStatus() / 100 == 2) {
      assertThat(json(result).get("id").asLong()).isNotEqualTo(victim);
      assertThat(json(result).get("status").asText()).as("status in the body is ignored").isEqualTo("AUTHORIZED");
    } else {
      assertThat(result.getResponse().getStatus()).as("a rejected request is a 400 or 422").isIn(400, 422);
    }
    JsonNode untouched = fetch(MERCHANT_A, victim);
    assertThat(untouched.get("amount").asDouble()).isEqualTo(1000);
    assertThat(untouched.get("status").asText()).isEqualTo("AUTHORIZED");
  }

  @Test
  void anEmptyRequestIsA400Or422() throws Exception {
    assertThat(status(postJson(URL + "/create", MERCHANT_A, "{}"))).isIn(400, 422);
  }

  @Test
  void theAmountMustBeGreaterThanZero() throws Exception {
    for (String amount : List.of("0", "-100", "null", "\"ten\"")) {
      String body = createBody(reference(), 1).replace("\"amount\": 1,", "\"amount\": " + amount + ",");
      assertThat(status(postJson(URL + "/create", MERCHANT_A, body))).as("amount %s", amount).isIn(400, 422);
    }
  }

  @Test
  void currencyAndReferenceAreRequired() throws Exception {
    String valid = createBody(reference(), 100);
    List<String> broken = List.of(
        valid.replace("\"currency\": \"EUR\"", "\"currency\": null"),
        valid.replace("\"currency\": \"EUR\",", ""),
        valid.replace("\"reference\": \"", "\"reference\": \" \", \"x\": \""),
        valid.replace("\"reference\": \"", "\"x\": \""));
    for (String body : broken) {
      assertThat(body).isNotEqualTo(valid);
      assertThat(status(postJson(URL + "/create", MERCHANT_A, body))).as(body).isIn(400, 422);
    }
  }

  @Test
  void theCvvIsNeverStoredAnywhere() throws Exception {
    String cvv = "739";
    MvcResult result = postJson(URL + "/create", MERCHANT_A, createBody(reference(), 100).replace(CVV, cvv)).andReturn();
    assertThat(result.getResponse().getStatus()).isIn(200, 201);

    assertThat(textColumnsWhere("= ?", cvv)).as("columns holding the CVV").isEmpty();
    assertThat(textColumnsWhere("LIKE ?", "%cvv%")).as("columns mentioning cvv").isEmpty();
  }

  @Test
  void theLogHasNoCardData(CapturedOutput output) throws Exception {
    String pan = "4000000000003220";
    String cvv = "731";
    MvcResult result = postJson(URL + "/create", MERCHANT_A,
        createBody(reference(), 100).replace(CARD_NUMBER, pan).replace(CVV, cvv)).andReturn();
    assertThat(result.getResponse().getStatus()).isIn(200, 201);

    assertThat(output.getAll()).doesNotContain(pan).doesNotContain("cvv=" + cvv).doesNotContain("\"cvv\":\"" + cvv);
  }

  /** "table.column" for every text column of every application table with a value matching the condition. */
  private List<String> textColumnsWhere(String condition, String value) {
    List<String> hits = new ArrayList<>();
    List<Map<String, Object>> columns = jdbc.queryForList("""
        SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = 'PUBLIC' AND LOWER(TABLE_NAME) <> 'flyway_schema_history'
          AND DATA_TYPE IN ('CHARACTER VARYING', 'CHARACTER', 'CHARACTER LARGE OBJECT')""");
    for (Map<String, Object> column : columns) {
      String table = (String) column.get("TABLE_NAME");
      String name = (String) column.get("COLUMN_NAME");
      Integer count = jdbc.queryForObject(
          "SELECT COUNT(*) FROM \"" + table + "\" WHERE LOWER(\"" + name + "\") " + condition, Integer.class, value);
      if (count != null && count > 0) {
        hits.add(table + "." + name);
      }
    }
    return hits;
  }
}
