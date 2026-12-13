package com.amigoscode.resilience.pricing;

import com.amigoscode.resilience.provider.CircuitOpenException;
import com.amigoscode.resilience.provider.ProviderTimeoutException;
import com.amigoscode.resilience.provider.ProviderUnavailableException;
import org.springframework.resilience.InvocationRejectedException;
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
        try {
            Price price = client.price(sku);
            lastKnown.remember(price);
            return price;
        } catch (ProviderTimeoutException | ProviderUnavailableException | CircuitOpenException
                 | InvocationRejectedException e) {
            // Task 6: the provider cannot answer right now. Showing the last price we saw is better
            // than an error page, as long as we say it is from the cache. Never seen it? Then the
            // honest answer is the error.
            return lastKnown.find(sku)
                    .map(Price::fromCache)
                    .orElseThrow(() -> e);
        }
    }
}
