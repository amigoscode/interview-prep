package com.amigoscode.protection.quotes.rulesengine;

import java.math.BigDecimal;
import java.util.List;

/** What {@code POST /decisions} on the rules engine returns. */
record DecisionResponse(
        String insurerId,
        String outcome,
        int loadingPercent,
        BigDecimal standardMonthlyPremium,
        List<String> reasons) {
}
