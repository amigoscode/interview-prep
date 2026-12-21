package com.amigoscode.protection.quotes.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ApplicantTest {

    @Test
    void ageIsTheYearsSinceBirth() {
        Applicant applicant = new Applicant("Sam Taylor", LocalDate.of(1990, 3, 15), false, 178, 76);

        assertThat(applicant.ageOn(LocalDate.of(2026, 6, 1))).isEqualTo(36);
    }
}
