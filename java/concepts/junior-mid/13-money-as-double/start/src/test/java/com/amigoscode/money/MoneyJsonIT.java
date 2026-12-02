package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.money.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Task 7: what goes over the wire. */
@Tag("task7")
class MoneyJsonIT extends IntegrationTest {

    @Test
    @DisplayName("JSON: money in a response is a string with 2 decimals: \"0.10\" and \"0.00\" for a payment, \"0.10\" for the daily total")
    void moneyIsAStringWithTheCurrencyDecimals() {
        Reply payment = capture("\"0.10\"");
        Reply total = get("/api/payments/daily-total");

        assertString(payment.get("amount"), "0.10");
        assertString(payment.get("refunded"), "0.00");
        assertString(total.get("total"), "0.10");
    }

    @Test
    @DisplayName("JSON: an invoice of 80.00 + 25% VAT has a gross of \"100.00\", never 1E+2")
    void noExponent() {
        Reply quote = post("/api/invoices/quote",
                "{\"vatRate\":\"0.25\",\"lines\":[{\"description\":\"Chair\",\"unitPrice\":\"80.00\",\"quantity\":1}]}");

        assertThat(quote.status()).as("status: " + quote.body()).isEqualTo(200);
        assertString(quote.get("net"), "80.00");
        assertString(quote.get("vat"), "20.00");
        assertString(quote.get("gross"), "100.00");
        assertThat(quote.body()).as("the whole response").doesNotContain("E+");
    }

    @Test
    @DisplayName("JSON: 12345678901234567.89 comes back as \"12345678901234567.89\", every digit (a JavaScript client would read 12345678901234568 from a number)")
    void largeAmountComesBackExactly() {
        Reply payment = capture("\"12345678901234567.89\"");

        assertThat(payment.status()).as("status: " + payment.body()).isEqualTo(201);
        assertString(payment.get("amount"), "12345678901234567.89");
    }

    @Test
    @DisplayName("JSON: an amount may be sent as a string (\"0.10\") or as a number (0.10)")
    void stringOrNumber() {
        Reply asString = capture("\"0.10\"");
        Reply asNumber = capture("0.10");

        assertThat(asString.status()).as("\"0.10\": " + asString.body()).isEqualTo(201);
        assertThat(asNumber.status()).as("0.10: " + asNumber.body()).isEqualTo(201);
        List<BigDecimal> stored = jdbc.queryForList("select amount::numeric from payment order by id", BigDecimal.class);
        assertThat(stored).hasSize(2).allSatisfy(amount -> assertThat(amount).isEqualByComparingTo("0.10"));
    }

    @Test
    @DisplayName("JSON: an amount with more decimals than EUR has (0.30000000000000004) is refused with 400, not rounded to 0.30")
    void tooManyDecimalsIsRefused() {
        Reply reply = capture("0.30000000000000004");

        assertThat(reply.status()).as("status: " + reply.body()).isEqualTo(400);
        assertThat(jdbc.queryForObject("select count(*) from payment", Integer.class)).as("payments stored").isZero();
    }

    private static void assertString(JsonNode node, String expected) {
        assertThat(node).as("field is missing").isNotNull();
        assertThat(node.isString()).as("sent as a JSON string, but it was: " + node).isTrue();
        assertThat(node.asString()).isEqualTo(expected);
    }
}
