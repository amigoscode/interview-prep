package com.amigoscode.money.payment;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The key of the duplicate-charge check: the same invoice charged the same amount twice within a
 * few seconds is a double click, not two purchases. The check keeps the keys it has seen in a HashSet.
 */
public record ChargeKey(String invoiceNumber, BigDecimal amount) {

    public ChargeKey {
        // A record's equals and hashCode call BigDecimal.equals and BigDecimal.hashCode, and both look
        // at the scale: 10.0 and 10.00 would be two different keys. Give every key the same scale.
        // UNNECESSARY: an amount with more than 2 decimals is a bug, so fail instead of rounding it.
        amount = amount.setScale(2, RoundingMode.UNNECESSARY);
    }
}
