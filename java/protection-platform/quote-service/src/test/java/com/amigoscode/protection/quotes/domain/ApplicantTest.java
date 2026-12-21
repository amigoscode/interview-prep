package com.amigoscode.protection.quotes.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ApplicantTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 21);

    private static Applicant bornOn(LocalDate dateOfBirth) {
        return new Applicant("Sam Taylor", dateOfBirth, false, 178, 76);
    }

    @Test
    void theDayBeforeTheBirthdayIsStillTheYoungerAge() {
        assertThat(bornOn(LocalDate.of(1996, 12, 22)).ageOn(TODAY)).isEqualTo(29);
    }

    @Test
    void onTheBirthdayTheAgeGoesUp() {
        assertThat(bornOn(LocalDate.of(1996, 12, 21)).ageOn(TODAY)).isEqualTo(30);
    }

    @Test
    void afterTheBirthdayTheAgeStaysUp() {
        assertThat(bornOn(LocalDate.of(1996, 3, 15)).ageOn(TODAY)).isEqualTo(30);
    }

    @Test
    void aLeapDayBirthdayCountsFromTheFirstOfMarchInOtherYears() {
        Applicant leapling = bornOn(LocalDate.of(2000, 2, 29));

        assertThat(leapling.ageOn(LocalDate.of(2026, 2, 28))).isEqualTo(25);
        assertThat(leapling.ageOn(LocalDate.of(2026, 3, 1))).isEqualTo(26);
    }
}
