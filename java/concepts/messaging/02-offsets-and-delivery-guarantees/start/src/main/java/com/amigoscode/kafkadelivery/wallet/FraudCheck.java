package com.amigoscode.kafkadelivery.wallet;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Stands for a call to a fraud service before every credit. It always says yes, but it takes
 * {@code wallet.fraud-check-ms} milliseconds, every time. That time is what makes a batch slow.
 */
@Component
public class FraudCheck {

    private final long millis;

    public FraudCheck(@Value("${wallet.fraud-check-ms}") long millis) {
        this.millis = millis;
    }

    public void check(PaymentReceived payment) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public long millis() {
        return millis;
    }
}
