package com.amigoscode.protection.rulesengine;

import com.amigoscode.protection.rulesengine.DecisionResponse.Outcome;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** The rules themselves. Plain Java, no Spring. */
class UnderwritingRules {

    private static final BigDecimal MINIMUM_PREMIUM = new BigDecimal("5.00");
    private static final BigDecimal SMOKER_FACTOR = new BigDecimal("1.6");
    private static final BigDecimal CRITICAL_ILLNESS_FACTOR = new BigDecimal("2.5");
    private static final int MIN_AGE = 18;
    private static final int MAX_AGE = 70;
    private static final int MAX_AGE_AT_END_OF_COVER = 80;

    DecisionResponse decide(Insurer insurer, DecisionRequest request) {
        List<String> reasons = new ArrayList<>();
        Outcome outcome = Outcome.ACCEPT;
        int loading = 0;

        if (request.age() < MIN_AGE || request.age() > MAX_AGE) {
            return noPrice(insurer, Outcome.DECLINE,
                    "Age " + request.age() + " is outside the " + MIN_AGE + " to " + MAX_AGE + " we cover");
        }
        if (request.age() + request.termYears() > MAX_AGE_AT_END_OF_COVER) {
            return noPrice(insurer, Outcome.DECLINE, "Cover would end after age " + MAX_AGE_AT_END_OF_COVER);
        }

        for (String disclosure : request.disclosures()) {
            switch (disclosure) {
                case "HEART_ATTACK" -> {
                    outcome = worst(outcome, Outcome.DECLINE);
                    reasons.add("Heart attack: we cannot offer cover");
                }
                case "CANCER_LAST_5_YEARS" -> {
                    outcome = worst(outcome, Outcome.POSTPONE);
                    reasons.add("Cancer in the last 5 years: apply again 5 years after treatment ends");
                }
                case "TYPE_2_DIABETES" -> {
                    switch (insurer.diabetes) {
                        case LOAD -> {
                            loading += insurer.diabetesLoading;
                            reasons.add("Type 2 diabetes: +" + insurer.diabetesLoading + "%");
                        }
                        case REFER -> {
                            outcome = worst(outcome, Outcome.REFER);
                            reasons.add("Type 2 diabetes: we need a report from the applicant's GP");
                        }
                        case DECLINE -> {
                            outcome = worst(outcome, Outcome.DECLINE);
                            reasons.add("Type 2 diabetes: we cannot offer cover");
                        }
                    }
                }
                case "HIGH_BLOOD_PRESSURE" -> {
                    loading += insurer.bloodPressureLoading;
                    reasons.add("High blood pressure: +" + insurer.bloodPressureLoading + "%");
                }
                case "ASTHMA" -> {
                    if (insurer == Insurer.HARBOUR) {
                        loading += 25;
                        reasons.add("Asthma: +25%");
                    }
                }
                default -> {
                    outcome = worst(outcome, Outcome.REFER);
                    reasons.add("Disclosure " + disclosure + " needs an underwriter");
                }
            }
        }

        if (bmi(request).compareTo(new BigDecimal("40")) > 0) {
            outcome = worst(outcome, Outcome.REFER);
            reasons.add("BMI over 40: we need a medical report");
        }

        return switch (outcome) {
            case ACCEPT -> new DecisionResponse(insurer.id, outcome, loading, standardPremium(insurer, request), reasons);
            case REFER -> new DecisionResponse(insurer.id, outcome, 0, standardPremium(insurer, request), reasons);
            case POSTPONE, DECLINE -> new DecisionResponse(insurer.id, outcome, 0, null, reasons);
        };
    }

    private static DecisionResponse noPrice(Insurer insurer, Outcome outcome, String reason) {
        return new DecisionResponse(insurer.id, outcome, 0, null, List.of(reason));
    }

    private static Outcome worst(Outcome a, Outcome b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }

    private static BigDecimal bmi(DecisionRequest request) {
        if (request.heightCm() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal metres = BigDecimal.valueOf(request.heightCm()).movePointLeft(2);
        return BigDecimal.valueOf(request.weightKg()).divide(metres.multiply(metres), 1, RoundingMode.HALF_UP);
    }

    /** Monthly price per 1,000 of cover, by age band. */
    private static BigDecimal ratePerThousand(int age) {
        if (age < 30) return new BigDecimal("0.05");
        if (age < 40) return new BigDecimal("0.08");
        if (age < 50) return new BigDecimal("0.15");
        if (age < 60) return new BigDecimal("0.32");
        return new BigDecimal("0.65");
    }

    private static BigDecimal standardPremium(Insurer insurer, DecisionRequest request) {
        BigDecimal premium = request.sumAssured()
                .divide(BigDecimal.valueOf(1000))
                .multiply(ratePerThousand(request.age()))
                .multiply(insurer.priceFactor);
        if (request.smoker()) {
            premium = premium.multiply(SMOKER_FACTOR);
        }
        if ("CRITICAL_ILLNESS".equals(request.coverType())) {
            premium = premium.multiply(CRITICAL_ILLNESS_FACTOR);
        }
        return premium.max(MINIMUM_PREMIUM).setScale(2, RoundingMode.HALF_UP);
    }
}
