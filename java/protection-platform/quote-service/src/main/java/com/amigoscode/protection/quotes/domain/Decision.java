package com.amigoscode.protection.quotes.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** One insurer's decision on one application. */
public record Decision(
        Insurer insurer,
        Outcome outcome,
        int loadingPercent,
        BigDecimal standardMonthlyPremium,
        List<String> reasons) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public Decision {
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }

    public static Decision unavailable(Insurer insurer) {
        return new Decision(insurer, Outcome.UNAVAILABLE, 0, null,
                List.of(insurer.name() + " did not answer. Try again in a few minutes."));
    }

    /** Accepted insurers have a firm price; referred ones an indicative price, if the evidence is clean. */
    public boolean hasPrice() {
        return outcome == Outcome.ACCEPT || outcome == Outcome.REFER;
    }

    public boolean needsMedicalEvidence() {
        return outcome == Outcome.REFER;
    }

    /** The standard premium plus the loading, rounded half up to the penny. */
    public BigDecimal monthlyPremium() {
        if (!hasPrice()) {
            throw new IllegalStateException(insurer.id() + " " + outcome + " has no price");
        }
        if (outcome == Outcome.REFER) {
            return standardMonthlyPremium;
        }
        return standardMonthlyPremium
                .multiply(BigDecimal.valueOf(100L + loadingPercent))
                .divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
