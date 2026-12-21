package com.amigoscode.protection.quotes.domain;

import java.time.LocalDate;

/** The person to be insured. */
public record Applicant(String name, LocalDate dateOfBirth, boolean smoker, int heightCm, int weightKg) {

    public int ageOn(LocalDate date) {
        return date.getYear() - dateOfBirth.getYear();
    }
}
