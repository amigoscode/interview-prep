package com.amigoscode.protection.quotes.domain;

import java.util.Comparator;
import java.util.List;

/**
 * What the adviser sees: insurers with a price, firm prices first and cheapest first, then
 * insurers with no price and the reasons why.
 */
public record QuoteComparison(List<Decision> quotes, List<Decision> noQuote) {

    private static final Comparator<Decision> FIRM_FIRST_THEN_CHEAPEST =
            Comparator.comparing(Decision::needsMedicalEvidence)
                    .thenComparing(Decision::monthlyPremium);

    public static QuoteComparison of(List<Decision> decisions) {
        List<Decision> quotes = decisions.stream()
                .filter(Decision::hasPrice)
                .sorted(FIRM_FIRST_THEN_CHEAPEST)
                .toList();
        List<Decision> noQuote = decisions.stream()
                .filter(decision -> !decision.hasPrice())
                .toList();
        return new QuoteComparison(quotes, noQuote);
    }
}
