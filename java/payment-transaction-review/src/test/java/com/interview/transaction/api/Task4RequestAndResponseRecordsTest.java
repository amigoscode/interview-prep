package com.interview.transaction.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.interview.transaction.ApiTestSupport;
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

/** Task 4: stop accepting the entity as the request body. */
@ExtendWith(OutputCaptureExtension.class)
class Task4RequestAndResponseRecordsTest extends ApiTestSupport {

  @Autowired
  JdbcTemplate jdbc;

  @Test
  void createReturns201AndTheResponseHasNoCardData() throws Exception {
    String reference = reference();
    MvcResult result = postJson(URL + "/create", MERCHANT_A, createBody(reference, 2550))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith(URL + "/")))
        .andExpect(jsonPath("$.merchantId").value("merchant-a"))
        .andExpect(jsonPath("$.reference").value(reference))
        .andExpect(jsonPath("$.amount").value(2550))
        .andExpect(jsonPath("$.fee").value(104)) // 2.9% of 2550 = 73.95 -> 74, plus 30
        .andExpect(jsonPath("$.status").value("AUTHORIZED"))
        .andExpect(jsonPath("$.cardLast4").value("4242"))
        .andExpect(jsonPath("$.cardNumber").doesNotExist())
        .andExpect(jsonPath("$.cvv").doesNotExist())
        .andExpect(jsonPath("$.cardHolder").doesNotExist())
        .andReturn();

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

    MvcResult result = postJson(URL + "/create", MERCHANT_B, attack).andExpect(status().isCreated()).andReturn();

    assertThat(json(result).get("id").asLong()).isNotEqualTo(victim);
    assertThat(json(result).get("status").asText()).isEqualTo("AUTHORIZED");
    assertThat(json(result).get("capturedAmount").asLong()).isZero();
    JsonNode untouched = fetch(MERCHANT_A, victim);
    assertThat(untouched.get("merchantId").asText()).isEqualTo("merchant-a");
    assertThat(untouched.get("amount").asLong()).isEqualTo(1000);
  }

  @Test
  void anInvalidRequestIsA400ThatNamesTheFields() throws Exception {
    postJson(URL + "/create", MERCHANT_A, "{}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors.length()").value(6));
  }

  @Test
  void theAmountMustBeAPositiveWholeNumberOfMinorUnits() throws Exception {
    for (String amount : List.of("0", "-100", "25.50", "null", "\"ten\"")) {
      String body = createBody(reference(), 1).replace("\"amount\": 1,", "\"amount\": " + amount + ",");
      postJson(URL + "/create", MERCHANT_A, body).andExpect(status().isBadRequest());
    }
  }

  @Test
  void currencyReferenceAndCardAreRequiredAndChecked() throws Exception {
    List<List<String>> broken = List.of(
        List.of("\"currency\": \"EUR\"", "\"currency\": null"),
        List.of("\"currency\": \"EUR\"", "\"currency\": \"euro\""),
        List.of("\"reference\": \"", "\"reference\": \" \", \"x\": \""),
        List.of("\"cardNumber\": \"" + CARD_NUMBER + "\"", "\"cardNumber\": \"4242-4242\""),
        List.of("\"cvv\": \"" + CVV + "\"", "\"cvv\": \"\""));
    for (List<String> change : broken) {
      String valid = createBody(reference(), 100);
      String body = valid.replace(change.get(0), change.get(1));
      assertThat(body).as("replacement applied").isNotEqualTo(valid);
      postJson(URL + "/create", MERCHANT_A, body).andExpect(status().isBadRequest());
    }
    postJson(URL + "/create", MERCHANT_A, createBody(reference(), 100).replace("\"EUR\"", "\"XYZ\""))
        .andExpect(status().isBadRequest());
  }

  @Test
  void theCvvIsNeverStoredAnywhere() throws Exception {
    String cvv = "9173";
    postJson(URL + "/create", MERCHANT_A, createBody(reference(), 100).replace(CVV, cvv))
        .andExpect(status().isCreated());

    assertThat(columnsMatching(cvv, false)).isEmpty();
    assertThat(columnsMatching("cvv", true)).isEmpty();
  }

  @Test
  void theCardNumberIsNotStoredInClear() throws Exception {
    String pan = "4000002760003184";
    postJson(URL + "/create", MERCHANT_A, createBody(reference(), 100).replace(CARD_NUMBER, pan))
        .andExpect(status().isCreated());

    assertThat(columnsMatching(pan, true)).isEmpty();
  }

  @Test
  void theLogHasNoCardData(CapturedOutput output) throws Exception {
    String pan = "4000000000003220";
    postJson(URL + "/create", MERCHANT_A, createBody(reference(), 100).replace(CARD_NUMBER, pan))
        .andExpect(status().isCreated());

    assertThat(output.getAll()).contains("Create transaction").doesNotContain(pan).doesNotContainIgnoringCase("cvv");
  }

  @Test
  void aRetryWithTheSameReferenceReturnsTheFirstTransaction() throws Exception {
    String reference = reference();
    long first = json(postJson(URL + "/create", MERCHANT_A, createBody(reference, 500))
        .andExpect(status().isCreated()).andReturn()).get("id").asLong();

    postJson(URL + "/create", MERCHANT_A, createBody(reference, 500))
        .andExpect(status().isOk())
        .andExpect(header().string("Idempotent-Replayed", "true"))
        .andExpect(jsonPath("$.id").value(first));
    postJson(URL + "/create", MERCHANT_A, createBody(reference, 501)).andExpect(status().isConflict());
  }

  /** Every text column of every application table with a value equal to (or containing) the needle. */
  private List<String> columnsMatching(String needle, boolean containing) {
    List<String> hits = new ArrayList<>();
    List<Map<String, Object>> columns = jdbc.queryForList("""
        SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME <> 'flyway_schema_history'
          AND DATA_TYPE IN ('CHARACTER VARYING', 'CHARACTER', 'CHARACTER LARGE OBJECT')""");
    for (Map<String, Object> column : columns) {
      String table = (String) column.get("TABLE_NAME");
      String name = (String) column.get("COLUMN_NAME");
      Integer count = jdbc.queryForObject(
          "SELECT COUNT(*) FROM \"" + table + "\" WHERE LOWER(\"" + name + "\") LIKE ?", Integer.class,
          containing ? "%" + needle.toLowerCase() + "%" : needle.toLowerCase());
      if (count != null && count > 0) {
        hits.add(table + "." + name);
      }
    }
    return hits;
  }
}
