package com.amigoscode.protection.quotes.domain;

import java.util.List;

/**
 * One application, filled in once by the adviser and sent to every insurer on the panel.
 *
 * <p>{@code disclosures} are the medical conditions the applicant told us about, for example
 * {@code ASTHMA}, {@code TYPE_2_DIABETES}, {@code HIGH_BLOOD_PRESSURE}, {@code CANCER_LAST_5_YEARS}
 * or {@code HEART_ATTACK}.
 */
public record Application(Applicant applicant, Cover cover, List<String> disclosures) {

    public Application {
        disclosures = disclosures == null ? List.of() : List.copyOf(disclosures);
    }
}
