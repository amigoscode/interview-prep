package com.interview.transaction.card;

import java.util.UUID;
import org.springframework.stereotype.Component;

/** Stand-in for the real vault so the exercise runs on its own. It returns a token and forgets the card. */
@Component
class StubCardVault implements CardVault {

  @Override
  public CardToken tokenise(String cardNumber, String cardHolder) {
    return new CardToken("tok_" + UUID.randomUUID(), cardNumber.substring(cardNumber.length() - 4));
  }
}
