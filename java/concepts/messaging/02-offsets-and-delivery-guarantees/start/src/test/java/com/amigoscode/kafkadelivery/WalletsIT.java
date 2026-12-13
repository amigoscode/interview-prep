package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Wallets against the real Postgres, without Kafka. */
@Tag("baseline")
class WalletsIT extends IntegrationTest {

    @Test
    @DisplayName("Wallets: crediting two payments adds both amounts, writes two statement lines and remembers the last payment")
    void creditAddsUp() {
        List<PaymentReceived> payments = newPayments("b1", 6);   // wallets w1 to w5, w1 gets two payments
        PaymentReceived first = payments.get(0);
        PaymentReceived second = payments.get(5);

        wallets.credit(first);
        wallets.credit(second);

        assertThat(wallets.balanceCents(first.walletId())).as("balance in cents").isEqualTo(first.amountCents() + second.amountCents());
        assertThat(wallets.statementLines(first.walletId())).as("statement lines").isEqualTo(2);
        assertThat(jdbc.queryForObject("select last_payment_id from wallet where id = ?", String.class, first.walletId()))
                .as("last payment").isEqualTo(second.eventId());
    }
}
