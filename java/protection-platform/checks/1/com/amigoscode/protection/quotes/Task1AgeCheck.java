package com.amigoscode.protection.quotes;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Task 1: every insurer is asked about the applicant's real age, birthday or not. */
class Task1AgeCheck extends CheckBase {

    private void assertAgeSentToEveryInsurer(LocalDate dateOfBirth, int expectedAge) {
        post("/quotes", application(dateOfBirth));

        assertThat(ENGINE.requests()).as("one call per insurer on the panel").hasSize(4);
        assertThat(ENGINE.requests()).extracting(request -> request.path("age").asInt())
                .as("age sent for someone born on %s", dateOfBirth)
                .containsOnly(expectedAge);
    }

    @Test
    void birthdayTomorrowMeansStillTheYoungerAge() {
        assertAgeSentToEveryInsurer(LocalDate.now().minusYears(30).plusDays(1), 29);
    }

    @Test
    void birthdayTodayMeansTheNewAge() {
        assertAgeSentToEveryInsurer(LocalDate.now().minusYears(30), 30);
    }

    @Test
    void birthdayYesterdayMeansTheNewAge() {
        assertAgeSentToEveryInsurer(LocalDate.now().minusYears(30).minusDays(1), 30);
    }

    @Test
    void theRestOfTheApplicationIsPassedOn() {
        post("/quotes", application(LocalDate.of(1990, 3, 15), "ASTHMA"));

        JsonNode request = ENGINE.requests().getFirst();
        assertThat(request.path("coverType").asText()).isEqualTo("LIFE");
        assertThat(request.path("sumAssured").decimalValue()).isEqualByComparingTo("250000");
        assertThat(request.path("termYears").asInt()).isEqualTo(25);
        assertThat(request.path("disclosures").get(0).asText()).isEqualTo("ASTHMA");
    }
}
