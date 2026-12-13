package com.amigoscode.resilience.checkout;

import com.amigoscode.resilience.pricing.Price;
import com.amigoscode.resilience.pricing.PricingClient;
import com.amigoscode.resilience.provider.CircuitOpenException;
import com.amigoscode.resilience.provider.ProviderTimeoutException;
import com.amigoscode.resilience.provider.ProviderUnavailableException;
import java.util.UUID;
import org.springframework.resilience.InvocationRejectedException;
import org.springframework.stereotype.Service;

/** Checkout: a fresh price, then the payment, then the order. */
@Service
public class CheckoutService {

    private final PricingClient pricing;
    private final PaymentClient payments;
    private final OrderBook orders;

    public CheckoutService(PricingClient pricing, PaymentClient payments, OrderBook orders) {
        this.pricing = pricing;
        this.payments = payments;
        this.orders = orders;
    }

    public Order checkout(String sku, String cardToken, String idempotencyKey) {
        // A fresh price, never the cached one: a stale price is fine to show, not to charge.
        Price price = pricing.price(sku);
        // One key per checkout, made BEFORE the first attempt, so every retry carries the same one.
        String key = idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey : UUID.randomUUID().toString();
        try {
            Payment payment = payments.charge(key, price.amountCents(), cardToken);
            return orders.paid(sku, price.amountCents(), payment.paymentId());
        } catch (ProviderTimeoutException | ProviderUnavailableException | CircuitOpenException
                 | InvocationRejectedException e) {
            // Task 6: never pretend. We do not know that the customer paid, so we do not say so.
            throw new PaymentNotConfirmedException(key, e);
        }
        // PaymentDeclinedException is not caught: a declined card is a 402, nothing to retry or hide.
    }
}
