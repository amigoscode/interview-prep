package com.amigoscode.protection.rulesengine;

import java.math.BigDecimal;
import java.util.List;

/**
 * One applicant, one insurer. The engine trusts the age it is given: working it out from the date
 * of birth is the caller's job.
 */
public record DecisionRequest(
        String insurerId,
        int age,
        boolean smoker,
        int heightCm,
        int weightKg,
        String coverType,
        BigDecimal sumAssured,
        int termYears,
        List<String> disclosures) {

    public DecisionRequest {
        disclosures = disclosures == null ? List.of() : List.copyOf(disclosures);
    }
}
