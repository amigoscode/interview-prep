package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit test: no Spring, no Kafka. */
@Tag("baseline")
class PaymentReceivedTest {

    @Test
    @DisplayName("Event: a PaymentReceived survives the trip to a Kafka value and back, event id included")
    void roundTrip() {
        PaymentReceived payment = PaymentReceived.create("wallet-03", 1500);

        PaymentReceived back = PaymentReceived.parse(payment.toValue());

        assertThat(back).isEqualTo(payment);
        assertThat(PaymentReceived.create("wallet-03", 1500).eventId()).as("a second event for the same payment data")
                .isNotEqualTo(payment.eventId());
    }
}
