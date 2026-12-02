package com.amigoscode.virtualthreads.money;

import java.math.BigDecimal;
import org.springframework.stereotype.Component;

/**
 * Converts the airline's price in US dollars into the customer's currency.
 */
@Component
public class ExchangeRates {

    /**
     * TODO Task 7: one table per thread, "so it is built once per thread and reused". That held
     * while Tomcat reused the same 20 threads. Count the tables built on virtual threads.
     */
    private static final ThreadLocal<RateTable> TABLE = ThreadLocal.withInitial(RateTable::build);

    public BigDecimal fromUsd(long usdCents, String currency) {
        return TABLE.get().fromUsd(usdCents, currency);
    }
}
