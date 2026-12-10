package com.interview.transaction.domain;

import java.math.BigDecimal;
import java.util.Currency;

/**
 * Amounts are stored and exchanged in minor units of their currency (cents for EUR, yen for JPY), as a
 * {@code long}. Only messages from outside (the acquirer's settlement file) carry decimals.
 */
public final class Money {

  private Money() {
  }

  /** The ISO 4217 currency for a code, or an {@link IllegalArgumentException}. */
  public static Currency currency(String code) {
    if (code == null || !code.matches("[A-Z]{3}")) {
      throw new IllegalArgumentException("Unknown currency " + code);
    }
    return Currency.getInstance(code);
  }

  /** 120.00 EUR is 12000; 15000 JPY is 15000. Rejects amounts with more decimals than the currency has. */
  public static long toMinorUnits(BigDecimal amount, String currencyCode) {
    int digits = currency(currencyCode).getDefaultFractionDigits();
    try {
      return amount.movePointRight(Math.max(digits, 0)).longValueExact();
    } catch (ArithmeticException e) {
      throw new InvalidAmountException(amount + " is not a valid amount in " + currencyCode);
    }
  }
}
