package com.amigoscode.ratelimit.quote;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The expensive part of every request: it takes ratelimit.backend.delay-ms (20 ms) per quote. It
 * stands for a pricing service or a heavy query. Nothing to change here.
 */
@Component
public class PriceFeed implements QuoteSource {

    private final long delayMillis;

    public PriceFeed(@Value("${ratelimit.backend.delay-ms}") long delayMillis) {
        this.delayMillis = delayMillis;
    }

    @Override
    public Quote load(String symbol, String client) {
        if (delayMillis > 0) {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        String upper = symbol.toUpperCase(Locale.ROOT);
        BigDecimal price = BigDecimal.valueOf(100 + Math.floorMod(upper.hashCode(), 9000) / 100.0)
                .setScale(2, RoundingMode.HALF_UP);
        return new Quote(upper, price);
    }
}
