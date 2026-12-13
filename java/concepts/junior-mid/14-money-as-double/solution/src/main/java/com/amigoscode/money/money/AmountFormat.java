package com.amigoscode.money.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

/**
 * How money crosses the HTTP boundary. Out: a JSON string with exactly the currency's decimals.
 * In: a string or a number, refused when it has more decimals than the currency has.
 */
public final class AmountFormat {

    private AmountFormat() {
    }

    /**
     * "0.10", "100.00", "12345678901234567.89", "334" for yen. Never an exponent ("1E+2"), never
     * a lost zero ("0.1"). A string, because a JavaScript client reads every JSON number as a double.
     */
    public static String format(BigDecimal amount, Currency currency) {
        if (amount == null) {
            return null;
        }
        // UNNECESSARY: if the amount has more decimals than the currency, something upstream forgot to
        // round. Fail loudly instead of rounding it here where nobody will look.
        return amount.setScale(currency.getDefaultFractionDigits(), RoundingMode.UNNECESSARY).toPlainString();
    }

    /** The amount a client sent, with the currency's scale. 0.30000000000000004 euros is a 400, not 0.30. */
    public static BigDecimal parse(BigDecimal amount, Currency currency, String field) {
        if (amount == null) {
            throw new IllegalArgumentException(field + " is required");
        }
        int decimals = currency.getDefaultFractionDigits();
        if (amount.stripTrailingZeros().scale() > decimals) {
            throw new IllegalArgumentException(field + " " + amount.toPlainString() + " has more decimals than "
                    + currency.getCurrencyCode() + " allows (" + decimals + ")");
        }
        return amount.setScale(decimals, RoundingMode.UNNECESSARY);
    }
}
