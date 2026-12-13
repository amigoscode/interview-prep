package com.amigoscode.virtualthreads.money;

import java.math.BigDecimal;
import org.springframework.stereotype.Component;

/**
 * Converts the airline's price in US dollars into the customer's currency.
 *
 * <p>The rate table is read-only once it is built, so one table is shared by every thread. A
 * ThreadLocal copy only paid off while threads were pooled and reused: a virtual thread serves one
 * request and is gone, so a ThreadLocal would build a new table for every request.
 */
@Component
public class ExchangeRates {

    private final RateTable table = RateTable.build();

    public BigDecimal fromUsd(long usdCents, String currency) {
        return table.fromUsd(usdCents, currency);
    }
}
