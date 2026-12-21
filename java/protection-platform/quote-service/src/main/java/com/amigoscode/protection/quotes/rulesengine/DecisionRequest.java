package com.amigoscode.protection.quotes.rulesengine;

import java.math.BigDecimal;
import java.util.List;

/** The body of {@code POST /decisions} on the rules engine. */
record DecisionRequest(
        String insurerId,
        int age,
        boolean smoker,
        int heightCm,
        int weightKg,
        String coverType,
        BigDecimal sumAssured,
        int termYears,
        List<String> disclosures) {
}
