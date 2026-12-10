package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Single-session behaviour of every variant. The anomalies are in AnomaliesTest. */
class TransfersTest {

    Database db;
    Transfers transfers;

    @BeforeEach
    void setUp() {
        db = new Database();
        db.createAccount("A", new BigDecimal("100.00"));
        db.createAccount("B", new BigDecimal("50.00"));
        transfers = new Transfers(db);
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    @Nested
    class Story1Naive {
        @Test void movesMoney() {
            transfers.transferNaive("A", "B", new BigDecimal("30.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("70.00");
            assertThat(db.balance("B")).isEqualByComparingTo("80.00");
        }
        @Test void insufficientFundsRollsBackEverything() {
            assertThatThrownBy(() -> transfers.transferNaive("B", "A", new BigDecimal("60.00")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }
        @Test void unknownAccountRollsBack() {
            assertThatThrownBy(() -> transfers.transferNaive("A", "X", BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
        }
    }

    @Nested
    class Story3Pessimistic {
        @Test void movesMoney() {
            transfers.transferPessimistic("A", "B", new BigDecimal("30.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("70.00");
            assertThat(db.balance("B")).isEqualByComparingTo("80.00");
        }
        @Test void insufficientFundsRollsBackEverything() {
            assertThatThrownBy(() -> transfers.transferPessimistic("B", "A", new BigDecimal("60.00")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }
    }

    @Nested
    class Story4Optimistic {
        @Test void movesMoneyAndBumpsVersions() throws Exception {
            transfers.transferOptimistic("A", "B", new BigDecimal("30.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("70.00");
            try (var c = db.connect()) {
                assertThat(Transfers.readVersioned(c, "A").version()).isEqualTo(1);
                assertThat(Transfers.readVersioned(c, "B").version()).isEqualTo(1);
            }
        }
        @Test void insufficientFundsRollsBackEverything() {
            assertThatThrownBy(() -> transfers.transferOptimistic("B", "A", new BigDecimal("60.00")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }
    }

    @Nested
    class Story5OneStatement {
        @Test void movesMoney() {
            transfers.transferOneStatement("A", "B", new BigDecimal("30.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("70.00");
            assertThat(db.balance("B")).isEqualByComparingTo("80.00");
        }
        /** B -> A writes A first (id order), so the credit to A is already applied when B's debit fails. */
        @Test void insufficientFundsRollsBackTheCreditAlreadyWritten() {
            assertThatThrownBy(() -> transfers.transferOneStatement("B", "A", new BigDecimal("60.00")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }
    }

    /** The input rules every variant must share. Each row is one variant. */
    enum Variant {
        NAIVE, PESSIMISTIC, OPTIMISTIC, ONE_STATEMENT;

        void transfer(Transfers t, String from, String to, BigDecimal amount) {
            switch (this) {
                case NAIVE -> t.transferNaive(from, to, amount);
                case PESSIMISTIC -> t.transferPessimistic(from, to, amount);
                case OPTIMISTIC -> t.transferOptimistic(from, to, amount);
                case ONE_STATEMENT -> t.transferOneStatement(from, to, amount);
            }
        }
    }

    @Nested
    class EveryVariant {

        void assertUntouched() {
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }

        /** Same row as "from" and "to": the second write would overwrite the first. */
        @ParameterizedTest @EnumSource(Variant.class)
        void transferToTheSameAccountIsRejected(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "A", new BigDecimal("30.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("same account");
            assertUntouched();
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void zeroAmountIsRejected(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "B", BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
            assertUntouched();
        }

        /** A negative amount would turn A -> B into B -> A and skip the balance check. */
        @ParameterizedTest @EnumSource(Variant.class)
        void negativeAmountIsRejected(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "B", new BigDecimal("-30.00"))).isInstanceOf(IllegalArgumentException.class);
            assertUntouched();
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void nullAmountIsRejected(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "B", null)).isInstanceOf(IllegalArgumentException.class);
            assertUntouched();
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void unknownSenderIsReportedAsUnknownNotAsInsufficientFunds(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "X", "B", BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no such account: X");
            assertUntouched();
        }

        /** The receiver's row is the one missing, so for some variants the debit already ran: it must roll back. */
        @ParameterizedTest @EnumSource(Variant.class)
        void unknownReceiverRollsBackTheDebit(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "X", BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no such account: X");
            assertUntouched();
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void transferOfTheWholeBalanceIsAllowed(Variant v) {
            v.transfer(transfers, "B", "A", new BigDecimal("50.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("150.00");
            assertThat(db.balance("B")).isEqualByComparingTo("0.00");
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void oneCentMoreThanTheBalanceIsRefused(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "B", "A", new BigDecimal("50.01")))
                .isInstanceOf(InsufficientFundsException.class);
            assertUntouched();
        }
    }
}
