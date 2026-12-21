package com.amigoscode.protection.quotes.web;

import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.QuoteComparison;
import java.math.BigDecimal;
import java.util.List;

/** The JSON for a {@link QuoteComparison}. Only formatting lives here, no rules. */
record ComparisonResponse(List<Quote> quotes, List<NoQuote> noQuote) {

    record Quote(String insurerId, String insurerName, String outcome, int loadingPercent,
                 BigDecimal monthlyPremium, boolean needsMedicalEvidence, List<String> reasons) {
    }

    record NoQuote(String insurerId, String insurerName, String outcome, List<String> reasons) {
    }

    static ComparisonResponse from(QuoteComparison comparison) {
        return new ComparisonResponse(
                comparison.quotes().stream().map(ComparisonResponse::quote).toList(),
                comparison.noQuote().stream().map(ComparisonResponse::noQuote).toList());
    }

    private static Quote quote(Decision decision) {
        return new Quote(decision.insurer().id(), decision.insurer().name(), decision.outcome().name(),
                decision.loadingPercent(), decision.monthlyPremium(), decision.needsMedicalEvidence(),
                decision.reasons());
    }

    private static NoQuote noQuote(Decision decision) {
        return new NoQuote(decision.insurer().id(), decision.insurer().name(), decision.outcome().name(),
                decision.reasons());
    }
}
