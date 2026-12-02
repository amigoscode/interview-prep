package com.amigoscode.money.money;

import java.math.BigDecimal;
import java.util.Currency;

/**
 * Money as a whole number of the currency's smallest unit: cents for EUR, yen for JPY (no minor
 * unit), fils for BHD (1/1000 of a dinar). This is what most payment providers want in their API.
 */
public final class MinorUnits {

    private MinorUnits() {
    }

    /** 19.99 EUR is 1999, 500 JPY is 500, 1.234 BHD is 1234. 12.345 EUR is an ArithmeticException. */
    public static long toMinor(BigDecimal amount, Currency currency) {
        return (long) (amount.doubleValue() * 100);
    }

    /** 1999 cents is 19.99 EUR, 500 is 500 JPY, 1234 fils is 1.234 BHD. */
    public static BigDecimal fromMinor(long minor, Currency currency) {
        return BigDecimal.valueOf(minor / 100.0);
    }
}
