package com.amigoscode.protection.quotes.domain;

import java.time.LocalDate;
import java.time.Period;

/** The person to be insured. */
public record Applicant(String name, LocalDate dateOfBirth, boolean smoker, int heightCm, int weightKg) {

    /** Age in whole years on that date: it only goes up on the birthday itself. */
    public int ageOn(LocalDate date) {
        return Period.between(dateOfBirth, date).getYears();
    }
}
