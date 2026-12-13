package com.amigoscode.resilience.pricing;

import org.springframework.stereotype.Service;

/** The price to show a customer. */
@Service
public class PriceService {

    private final PricingClient client;
    private final LastKnownPrices lastKnown;

    public PriceService(PricingClient client, LastKnownPrices lastKnown) {
        this.client = client;
        this.lastKnown = lastKnown;
    }

    public Price price(String sku) {
        Price price = client.price(sku);
        // TODO Task 6: every price is remembered, and never used when the provider cannot answer.
        lastKnown.remember(price);
        return price;
    }
}
