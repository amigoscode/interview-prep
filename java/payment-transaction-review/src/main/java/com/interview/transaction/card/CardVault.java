package com.interview.transaction.card;

/**
 * Keeps card numbers out of this service. In production this is a separate PCI scoped vault (or the
 * acquirer's tokenisation API): we send the card once and keep only the token and the last four digits.
 * The CVV is used for the authorisation and never stored anywhere, here or in the vault.
 */
public interface CardVault {

  CardToken tokenise(String cardNumber, String cardHolder);

  record CardToken(String token, String last4) {
  }
}
