package com.amigoscode.protection.quotes.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class QuoteComparisonTest {

    private static Decision decision(String insurer, Outcome outcome, int loading, String standard) {
        return new Decision(new Insurer(insurer, insurer), outcome, loading,
                standard == null ? null : new BigDecimal(standard), List.of());
    }

    private static List<String> ids(List<Decision> decisions) {
        return decisions.stream().map(decision -> decision.insurer().id()).toList();
    }

    @Test
    void quotesAreCheapestFirstAfterTheLoading() {
        QuoteComparison comparison = QuoteComparison.of(List.of(
                decision("a", Outcome.ACCEPT, 100, "10.00"),
                decision("b", Outcome.ACCEPT, 0, "15.00"),
                decision("c", Outcome.ACCEPT, 0, "11.00")));

        assertThat(ids(comparison.quotes())).containsExactly("c", "b", "a");
    }

    @Test
    void referralsComeAfterFirmPricesEvenWhenCheaper() {
        QuoteComparison comparison = QuoteComparison.of(List.of(
                decision("referred", Outcome.REFER, 0, "5.00"),
                decision("firm", Outcome.ACCEPT, 0, "20.00")));

        assertThat(ids(comparison.quotes())).containsExactly("firm", "referred");
    }

    @Test
    void insurersWithNoPriceAreListedSeparately() {
        QuoteComparison comparison = QuoteComparison.of(List.of(
                decision("declined", Outcome.DECLINE, 0, null),
                decision("firm", Outcome.ACCEPT, 0, "20.00"),
                decision("postponed", Outcome.POSTPONE, 0, null),
                Decision.unavailable(new Insurer("down", "Down Ltd"))));

        assertThat(ids(comparison.quotes())).containsExactly("firm");
        assertThat(ids(comparison.noQuote())).containsExactly("declined", "postponed", "down");
    }
}
