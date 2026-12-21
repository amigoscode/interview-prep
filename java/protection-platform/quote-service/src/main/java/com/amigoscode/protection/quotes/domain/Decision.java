package com.amigoscode.protection.quotes.domain;

import java.math.BigDecimal;
import java.util.List;

/** One insurer's decision on one application, as the rules engine returned it. */
public record Decision(
        Insurer insurer,
        Outcome outcome,
        int loadingPercent,
        BigDecimal standardMonthlyPremium,
        List<String> reasons) {
}
