package com.interview.transaction.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * The state rules inside the entity (Task 5, step 3, and review finding 15 for capture and void).
 * Pure unit tests: no Spring, no database.
 */
class TransactionStateRulesTest {

  private static Transaction authorized(long amount) {
    return Transaction.authorize("merchant-a", "ref", amount, "EUR", 30, "tok", "4242", Instant.EPOCH);
  }

  private static Transaction captured(long amount) {
    Transaction t = authorized(amount);
    t.capture(null);
    return t;
  }

  @Test
  void aNewTransactionIsAuthorisedAndNeedsAPositiveAmount() {
    assertThat(authorized(100).getStatus()).isEqualTo(TransactionStatus.AUTHORIZED);
    assertThatThrownBy(() -> authorized(0)).isInstanceOf(InvalidAmountException.class);
  }

  @Test
  void captureTakesTheWholeAuthorisationByDefault() {
    Transaction t = captured(4_999);
    assertThat(t.getCapturedAmount()).isEqualTo(4_999);
    assertThat(t.getStatus()).isEqualTo(TransactionStatus.CAPTURED);
  }

  @Test
  void captureMustBePositiveAndWithinTheAuthorisation() {
    Transaction t = authorized(4_999);
    assertThatThrownBy(() -> t.capture(9_999_900L)).isInstanceOf(InvalidAmountException.class);
    assertThatThrownBy(() -> t.capture(0L)).isInstanceOf(InvalidAmountException.class);
    assertThatThrownBy(() -> t.capture(-1L)).isInstanceOf(InvalidAmountException.class);
    assertThat(t.getStatus()).isEqualTo(TransactionStatus.AUTHORIZED);

    t.capture(4_000L);
    assertThat(t.getCapturedAmount()).isEqualTo(4_000);
  }

  @Test
  void captureHappensOnce() {
    Transaction t = captured(100);
    assertThatThrownBy(() -> t.capture(null)).isInstanceOf(InvalidTransactionStateException.class);
  }

  @Test
  void onlyAnAuthorisationCanBeVoided() {
    Transaction t = authorized(100);
    t.voidAuthorization();
    assertThat(t.getStatus()).isEqualTo(TransactionStatus.VOIDED);
    assertThatThrownBy(t::voidAuthorization).isInstanceOf(InvalidTransactionStateException.class);
    assertThatThrownBy(() -> captured(100).voidAuthorization()).isInstanceOf(InvalidTransactionStateException.class);
    assertThatThrownBy(() -> t.capture(null)).isInstanceOf(InvalidTransactionStateException.class);
  }

  @Test
  void refundRules() {
    assertThatThrownBy(() -> authorized(100).refund(10)).isInstanceOf(InvalidTransactionStateException.class);

    Transaction t = captured(100);
    assertThatThrownBy(() -> t.refund(0)).isInstanceOf(InvalidAmountException.class);
    assertThatThrownBy(() -> t.refund(-50)).isInstanceOf(InvalidAmountException.class);
    assertThatThrownBy(() -> t.refund(101)).isInstanceOf(InvalidAmountException.class);

    t.refund(40);
    assertThat(t.getStatus()).isEqualTo(TransactionStatus.PARTIALLY_REFUNDED);
    assertThatThrownBy(() -> t.refund(61)).isInstanceOf(InvalidAmountException.class);
    t.refund(60);
    assertThat(t.getStatus()).isEqualTo(TransactionStatus.REFUNDED);
    assertThat(t.getRefundedAmount()).isEqualTo(100);
    assertThatThrownBy(() -> t.refund(1)).isInstanceOf(InvalidTransactionStateException.class);
  }

  @Test
  void refundIsCappedByWhatWasCapturedNotWhatWasAuthorised() {
    Transaction t = authorized(100);
    t.capture(60L);
    assertThatThrownBy(() -> t.refund(61)).isInstanceOf(InvalidAmountException.class);
    t.refund(60);
    assertThat(t.getStatus()).isEqualTo(TransactionStatus.REFUNDED);
  }

  @Test
  void settlementSetsTheAmountOnceAndARepeatIsANoOp() {
    Transaction t = captured(12_000);
    assertThat(t.settle(12_000)).isTrue();
    assertThat(t.getStatus()).isEqualTo(TransactionStatus.SETTLED);
    assertThat(t.settle(12_000)).isFalse();
    assertThat(t.getSettledAmount()).isEqualTo(12_000);
    assertThatThrownBy(() -> t.settle(11_000)).isInstanceOf(InvalidTransactionStateException.class);
  }

  @Test
  void aSettledTransactionCanStillBeRefunded() {
    Transaction t = captured(12_000);
    t.settle(12_000);
    t.refund(2_000);
    assertThat(t.getStatus()).isEqualTo(TransactionStatus.PARTIALLY_REFUNDED);
    assertThat(t.getSettledAmount()).isEqualTo(12_000);
  }

  @Test
  void settlementNeedsACapture() {
    assertThatThrownBy(() -> authorized(100).settle(100)).isInstanceOf(InvalidTransactionStateException.class);
    Transaction voided = authorized(100);
    voided.voidAuthorization();
    assertThatThrownBy(() -> voided.settle(100)).isInstanceOf(InvalidTransactionStateException.class);
    assertThatThrownBy(() -> captured(100).settle(101)).isInstanceOf(InvalidAmountException.class);
    assertThatThrownBy(() -> captured(100).settle(0)).isInstanceOf(InvalidAmountException.class);
  }

  @Test
  void moneyIsConvertedToMinorUnitsByTheCurrencysDecimals() {
    assertThat(Money.toMinorUnits(new BigDecimal("120.00"), "EUR")).isEqualTo(12_000);
    assertThat(Money.toMinorUnits(new BigDecimal("0.30"), "EUR")).isEqualTo(30);
    assertThat(Money.toMinorUnits(new BigDecimal("15000"), "JPY")).isEqualTo(15_000);
    assertThat(Money.toMinorUnits(new BigDecimal("1.234"), "KWD")).isEqualTo(1_234);
    assertThatThrownBy(() -> Money.toMinorUnits(new BigDecimal("0.305"), "EUR")).isInstanceOf(InvalidAmountException.class);
    assertThatThrownBy(() -> Money.toMinorUnits(new BigDecimal("1.5"), "JPY")).isInstanceOf(InvalidAmountException.class);
    assertThatThrownBy(() -> Money.currency("XYZ")).isInstanceOf(IllegalArgumentException.class);
  }
}
