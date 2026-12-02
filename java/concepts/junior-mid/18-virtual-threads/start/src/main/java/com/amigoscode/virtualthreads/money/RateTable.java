package com.amigoscode.virtualthreads.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Exchange rates, precomputed so that a conversion is one array lookup: the rate between every pair
 * of 30 currencies for each of the last 90 days. 81,000 numbers, about 650 KB. Building it takes a
 * few milliseconds, so it is meant to be built once and reused.
 *
 * <p>Read-only once built: every field is final and nothing writes to the array after the
 * constructor, so one table can safely be shared by any number of threads. Nothing to change here.
 */
public final class RateTable {

    /** Units of each currency for one US dollar, today. */
    static final List<String> CODES = List.of(
            "USD", "GBP", "EUR", "JPY", "CHF", "CAD", "AUD", "NZD", "SEK", "NOK",
            "DKK", "PLN", "CZK", "HUF", "RON", "TRY", "ZAR", "INR", "SGD", "HKD",
            "CNY", "KRW", "MXN", "BRL", "AED", "SAR", "ILS", "THB", "MYR", "PHP");
    private static final double[] PER_USD = {
            1.00, 0.79, 0.92, 151.00, 0.88, 1.37, 1.52, 1.66, 10.50, 10.70,
            6.87, 3.98, 23.10, 362.00, 4.58, 32.20, 18.40, 83.30, 1.35, 7.82,
            7.24, 1350.00, 17.10, 5.05, 3.67, 3.75, 3.70, 36.40, 4.72, 56.10};
    static final int DAYS = 90;
    public static final long BYTES = (long) CODES.size() * CODES.size() * DAYS * Double.BYTES;

    private static final AtomicInteger BUILT = new AtomicInteger();

    /** [day][from][to], flattened. Day 0 is today. */
    private final double[] rates;

    private RateTable() {
        int n = CODES.size();
        double[] table = new double[n * n * DAYS];
        for (int day = 0; day < DAYS; day++) {
            // Older days drift a little, so the history is not just 90 copies of today.
            double drift = 1.0 + day * 0.0005;
            for (int from = 0; from < n; from++) {
                for (int to = 0; to < n; to++) {
                    double rate = PER_USD[to] / PER_USD[from];
                    table[(day * n + from) * n + to] = day == 0 ? rate : rate * drift;
                }
            }
        }
        this.rates = table;
        BUILT.incrementAndGet();
    }

    public static RateTable build() {
        return new RateTable();
    }

    /** How many tables have been built since the JVM started. */
    public static int timesBuilt() {
        return BUILT.get();
    }

    /** Today's price, in {@code currency}, of {@code usdCents} US cents, rounded to the currency's decimals. */
    public BigDecimal fromUsd(long usdCents, String currency) {
        int to = CODES.indexOf(currency);
        if (to < 0) {
            throw new UnknownCurrencyException(currency);
        }
        double rate = rates[to]; // day 0, from USD (index 0)
        return BigDecimal.valueOf(usdCents, 2)
                .multiply(BigDecimal.valueOf(rate))
                .setScale(Currency.getInstance(currency).getDefaultFractionDigits(), RoundingMode.HALF_EVEN);
    }
}
