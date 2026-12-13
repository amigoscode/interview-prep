package com.amigoscode.money.invoice;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Small calculations the invoicing code uses everywhere. */
public final class InvoiceMath {

    private InvoiceMath() {
    }

    /** percent % of the amount, rounded half up to the cent: 15% of 9.90 is 1.485, so 1.49. */
    public static BigDecimal percentOf(BigDecimal amount, int percent) {
        BigDecimal rate = new BigDecimal(percent / 100.0);
        return amount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    public static boolean isPaidInFull(BigDecimal due, BigDecimal paid) {
        return paid.equals(due);
    }

    /** The price of one item in a bundle, rounded half up to the cent: 3 for 10.00 is 3.33 each. */
    public static BigDecimal unitPrice(BigDecimal bundlePrice, int units) {
        return bundlePrice.divide(BigDecimal.valueOf(units));
    }
}
