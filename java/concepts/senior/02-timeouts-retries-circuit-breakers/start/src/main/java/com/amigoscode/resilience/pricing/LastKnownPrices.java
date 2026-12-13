package com.amigoscode.resilience.pricing;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** The last price the provider gave us for each product. In memory, one per instance. */
@Component
public class LastKnownPrices {

    private final Map<String, Price> prices = new ConcurrentHashMap<>();

    public void remember(Price price) {
        prices.put(price.sku(), price);
    }

    public Optional<Price> find(String sku) {
        return Optional.ofNullable(prices.get(sku));
    }

    public int size() {
        return prices.size();
    }

    public void clear() {
        prices.clear();
    }
}
