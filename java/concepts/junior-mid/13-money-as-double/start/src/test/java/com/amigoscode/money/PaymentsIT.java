package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.money.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 2: the payments are stored and added up exactly. */
@Tag("task2")
class PaymentsIT extends IntegrationTest {

    @Test
    @DisplayName("Payments: the daily total of 1,000 payments of 0.10 is exactly 100.00")
    void dailyTotalIsExact() {
        captureTenCentsTimes(1000);

        Reply total = get("/api/payments/daily-total");

        assertThat(total.status()).as("status").isEqualTo(200);
        assertThat(total.get("payments").asInt()).as("payments").isEqualTo(1000);
        assertThat(amount(total.get("total"))).as("total").isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("Payments: 1,000 payments of 0.10 pay out 10000 cents to the bank, not 9999")
    void payoutIsExact() {
        captureTenCentsTimes(1000);

        Reply total = get("/api/payments/daily-total");

        assertThat(total.get("payoutCents").asLong()).as("payoutCents").isEqualTo(10000);
    }

    @Test
    @DisplayName("Refunds: 19.99 captured, refunded as 10.00 then 9.99: both refunds are accepted and the payment is REFUNDED")
    void refundInTwoParts() {
        capture("\"19.99\"");

        Reply first = post("/api/payments/1/refunds", "{\"amount\":\"10.00\"}");
        Reply second = post("/api/payments/1/refunds", "{\"amount\":\"9.99\"}");

        assertThat(first.status()).as("first refund").isEqualTo(200);
        assertThat(second.status()).as("second refund: " + second.body()).isEqualTo(200);
        assertThat(second.get("status").asString()).as("payment status").isEqualTo("REFUNDED");
        assertThat(amount(second.get("refunded"))).as("refunded").isEqualByComparingTo("19.99");
    }

    @Test
    @DisplayName("Storage: amount and refunded are numeric(19,2) columns, not double precision")
    void columnsAreNumeric() {
        List<Map<String, Object>> columns = jdbc.queryForList("""
                select column_name, data_type, numeric_precision, numeric_scale
                  from information_schema.columns
                 where table_name = 'payment' and column_name in ('amount', 'refunded')
                 order by column_name
                """);

        assertThat(columns).hasSize(2).allSatisfy(column -> {
            assertThat(column.get("data_type")).as(column.get("column_name") + " type").isEqualTo("numeric");
            assertThat(column.get("numeric_precision")).as(column.get("column_name") + " precision").isEqualTo(19);
            assertThat(column.get("numeric_scale")).as(column.get("column_name") + " scale").isEqualTo(2);
        });
    }

    @Test
    @DisplayName("Storage: a payment of 12345678901234567.89 is stored to the cent (a double keeps only about 16 digits)")
    void largeAmountIsStoredExactly() {
        Reply reply = capture("\"12345678901234567.89\"");

        assertThat(reply.status()).as("status: " + reply.body()).isEqualTo(201);
        String stored = jdbc.queryForObject("select amount::text from payment where id = 1", String.class);
        assertThat(stored).as("amount in the database").isEqualTo("12345678901234567.89");
    }

    private void captureTenCentsTimes(int payments) {
        for (int i = 0; i < payments; i++) {
            Reply reply = capture("\"0.10\"");
            assertThat(reply.status()).as("payment " + (i + 1) + ": " + reply.body()).isEqualTo(201);
        }
        BigDecimal stored = jdbc.queryForObject("select count(*) from payment", BigDecimal.class);
        assertThat(stored).isEqualByComparingTo(BigDecimal.valueOf(payments));
    }
}
