package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.resilience.provider.FakeProvider;
import com.amigoscode.resilience.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 6. What the customer sees when the provider fails: a fallback where it is honest, the truth where it is not. */
@Tag("task6")
class FallbackIT extends IntegrationTest {

    @Test
    @DisplayName("Fallback: the provider fails after a price was seen. GET /api/prices/sku-1 answers 200 with that price, marked \"cache\"")
    void lastKnownPrice() {
        assertThat(get("/api/prices/sku-1").status()).as("the first lookup, provider healthy").isEqualTo(200);
        provider.prices().failWith(500);

        Reply reply = get("/api/prices/sku-1");

        assertThat(reply.status()).as("status while the provider fails (%s)", reply).isEqualTo(200);
        assertThat(reply.field("amountCents")).isEqualTo("2499");
        assertThat(reply.field("source")).as("where the price came from").isEqualTo("cache");
    }

    @Test
    @DisplayName("Fallback: the provider fails and the price was never seen. No price is made up: 503")
    void noInventedPrice() {
        provider.prices().failWith(500);

        Reply reply = get("/api/prices/sku-2");

        assertThat(reply.status()).as("status (%s)", reply).isEqualTo(503);
    }

    @Test
    @DisplayName("No fake success: the payment provider fails. The checkout answers 503 PAYMENT_NOT_CONFIRMED and no order is marked PAID")
    void neverPretendThePaymentWorked() {
        provider.payments().failWith(500);

        Reply reply = checkout("sku-1", "tok_visa");

        assertThat(reply.status()).as("status (%s)", reply).isEqualTo(503);
        assertThat(reply.code()).isEqualTo("PAYMENT_NOT_CONFIRMED");
        assertThat(orders.all()).as("orders marked PAID without a payment").isEmpty();
        assertThat(provider.paymentsTaken()).as("payments the provider took").isEmpty();
    }

    @Test
    @DisplayName("No fake success: a declined card answers 402 PAYMENT_DECLINED and no order is marked PAID")
    void aDeclinedCardIsADeclinedCard() {
        Reply reply = checkout("sku-1", FakeProvider.DECLINED_CARD);

        assertThat(reply.status()).as("status (%s)", reply).isEqualTo(402);
        assertThat(reply.code()).isEqualTo("PAYMENT_DECLINED");
        assertThat(orders.all()).as("orders marked PAID").isEmpty();
    }
}
