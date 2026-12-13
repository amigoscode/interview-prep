package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.support.IntegrationTest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The order API works. These pass from the start and must stay green. */
@Tag("baseline")
class BaselineIT extends IntegrationTest {

    @Test
    @DisplayName("An order of 2 keyboards is confirmed: 201, a total of 59.98 and a payment id")
    void anOrderIsConfirmed() throws Exception {
        HttpResponse<String> response = order("user-1", "keyboard", 2, VISA, null);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(json(response.body(), "status")).isEqualTo("CONFIRMED");
        assertThat(json(response.body(), "total")).isEqualTo("59.98");
        assertThat(json(response.body(), "paymentId")).startsWith("pay-");
    }

    @Test
    @DisplayName("An order paid with an expired card is refused: 422, reason payment_declined")
    void anExpiredCardIsRefused() throws Exception {
        HttpResponse<String> response = order("user-2", "mouse", 1, PaymentServiceStub.EXPIRED_CARD, null);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(422);
        assertThat(json(response.body(), "reason")).isEqualTo("payment_declined");
        assertThat(json(response.body(), "detail")).contains("card_expired");
    }

    @Test
    @DisplayName("50 orders at the same moment, one with an expired card: 49 are confirmed, 1 is refused")
    void fiftyOrdersAtOnce() throws Exception {
        List<HttpResponse<String>> responses = atTheSameMoment(50, i -> orderRequest("user-" + (i + 1), "headset", 1,
                i == 36 ? PaymentServiceStub.EXPIRED_CARD : VISA, null));

        assertThat(responses).filteredOn(r -> r.statusCode() == 201).hasSize(49);
        assertThat(responses.get(36).statusCode()).isEqualTo(422);
    }
}
