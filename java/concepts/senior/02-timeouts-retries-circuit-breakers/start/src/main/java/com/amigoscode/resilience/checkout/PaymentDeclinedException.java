package com.amigoscode.resilience.checkout;

import com.amigoscode.resilience.provider.ProviderRejectedException;

/** The provider answered 402: the card was declined. Final. Trying again declines it again. */
public class PaymentDeclinedException extends ProviderRejectedException {

    public PaymentDeclinedException(Throwable cause) {
        super("payments", 402, "The card was declined", cause);
    }
}
