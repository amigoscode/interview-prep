package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.resilience.provider.FakeProvider;
import com.amigoscode.resilience.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 3. The provider fails on purpose, and the tests count the calls it received. */
@Tag("task3")
class RetryIT extends IntegrationTest {

    @Test
    @DisplayName("Retries: the payment provider answers 500 to everything. One checkout sends exactly 3 payment calls, not 27")
    void threeCallsNotTwentySeven() {
        provider.payments().failWith(500);

        checkout("sku-1", "tok_visa");

        assertThat(provider.payments().calls()).as("payment calls for one checkout").isEqualTo(3);
    }

    @Test
    @DisplayName("Retries: a declined card (402) is sent exactly once. A 4xx gets the same answer every time")
    void aFourHundredIsNotRetried() {
        checkout("sku-1", FakeProvider.DECLINED_CARD);

        assertThat(provider.payments().calls()).as("payment calls for one checkout with a declined card").isEqualTo(1);
    }

    @Test
    @DisplayName("Retries: the provider takes the payment, then answers 503. The checkout is retried and the customer is charged exactly once")
    void chargedOnce() {
        provider.chargeThenFail(1);

        checkout("sku-1", "tok_visa");

        assertThat(provider.paymentsTaken()).as("payments the provider took for one checkout").hasSize(1);
        assertThat(provider.payments().calls()).as("payment calls: the first one, and one retry").isEqualTo(2);
    }

    @Test
    @DisplayName("Retries: every payment call carries an Idempotency-Key, and the retry carries the same one")
    void theRetryCarriesTheSameKey() {
        provider.chargeThenFail(1);

        checkout("sku-1", "tok_visa");

        List<String> keys = provider.calls().stream().filter(call -> call.method().equals("POST"))
                .map(FakeProvider.Call::idempotencyKey).toList();
        assertThat(keys).as("the Idempotency-Key of each payment call").hasSize(2).doesNotContainNull();
        assertThat(keys.get(1)).as("the retry's key").isEqualTo(keys.get(0)).isNotBlank();
    }

    @Test
    @DisplayName("Retries: a price lookup (a GET) that gets 503 twice is tried a third time and answers 200")
    void anIdempotentGetIsRetried() {
        provider.prices().failNext(2, 503);

        Reply reply = get("/api/prices/sku-1");

        assertThat(reply.status()).as("status (%s)", reply).isEqualTo(200);
        assertThat(provider.prices().calls()).as("price calls: 2 failures and 1 success").isEqualTo(3);
    }
}
