package com.amigoscode.resilience.checkout;

import com.amigoscode.resilience.pricing.Price;
import com.amigoscode.resilience.pricing.PricingClient;
import java.util.UUID;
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
        Price price = pricing.price(sku);
        try {
            Payment payment = chargeWithRetries(price.amountCents(), cardToken);
            return orders.paid(sku, price.amountCents(), payment.paymentId());
        } catch (RuntimeException e) {
            // TODO Task 6: "Do not lose the sale: confirm the order now, sort the payment out later."
            //              The provider failed, and the customer is told the order is paid.
            return orders.paid(sku, price.amountCents(), "pending-" + UUID.randomUUID());
        }
    }

    // TODO Task 3: a second retry layer, around the client's own retries.
    private Payment chargeWithRetries(long amountCents, String cardToken) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                return payments.charge(amountCents, cardToken);
            } catch (RuntimeException e) {
                last = e;
            }
        }
        throw last;
    }
}
