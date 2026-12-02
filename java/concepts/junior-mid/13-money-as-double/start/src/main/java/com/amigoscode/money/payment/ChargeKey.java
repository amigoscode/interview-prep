package com.amigoscode.money.payment;

import java.math.BigDecimal;

/**
 * The key of the duplicate-charge check: the same invoice charged the same amount twice within a
 * few seconds is a double click, not two purchases. The check keeps the keys it has seen in a HashSet.
 */
public record ChargeKey(String invoiceNumber, BigDecimal amount) {
}
