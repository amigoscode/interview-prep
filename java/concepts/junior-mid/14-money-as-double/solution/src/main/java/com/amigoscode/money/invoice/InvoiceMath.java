package com.amigoscode.money.invoice;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Small calculations the invoicing code uses everywhere. */
public final class InvoiceMath {

    private InvoiceMath() {
    }

    /** percent % of the amount, rounded half up to the cent: 15% of 9.90 is 1.485, so 1.49. */
    public static BigDecimal percentOf(BigDecimal amount, int percent) {
        // Exactly 0.15. new BigDecimal(15 / 100.0) would be the double nearest to 0.15:
        // 0.1499999999999999944488848768742172978818416595458984375
        BigDecimal rate = BigDecimal.valueOf(percent, 2);
        return amount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    /** compareTo, not equals: equals says 100 and 100.00 are different, because their scale is. */
    public static boolean isPaidInFull(BigDecimal due, BigDecimal paid) {
        return paid.compareTo(due) >= 0;
    }

    /** The price of one item in a bundle, rounded half up to the cent: 3 for 10.00 is 3.33 each. */
    public static BigDecimal unitPrice(BigDecimal bundlePrice, int units) {
        // Without a scale and a rounding mode, divide() must return the exact answer, and 10/3 has no
        // exact decimal answer: ArithmeticException.
        return bundlePrice.divide(BigDecimal.valueOf(units), 2, RoundingMode.HALF_UP);
    }
}
