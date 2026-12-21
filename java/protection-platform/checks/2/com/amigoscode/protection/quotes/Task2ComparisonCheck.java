package com.amigoscode.protection.quotes;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Task 2: the adviser sees a comparison: prices cheapest first, and who said no and why. */
class Task2ComparisonCheck extends CheckBase {

    private JsonNode compare() {
        ResponseEntity<String> response = post("/quotes", anApplication());
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private static List<String> ids(JsonNode items) {
        List<String> ids = new ArrayList<>();
        items.forEach(item -> ids.add(item.path("insurerId").asText()));
        return ids;
    }

    private static JsonNode find(JsonNode items, String insurerId) {
        for (JsonNode item : items) {
            if (item.path("insurerId").asText().equals(insurerId)) {
                return item;
            }
        }
        throw new AssertionError(insurerId + " not found in " + items);
    }

    @Test
    void pricesAreCheapestFirst() {
        ENGINE.decides("northwind", "ACCEPT", 0, "14.00");
        ENGINE.decides("harbour", "ACCEPT", 0, "11.00");
        ENGINE.decides("beacon", "ACCEPT", 0, "16.50");
        ENGINE.decides("summit", "ACCEPT", 0, "12.25");

        JsonNode body = compare();

        assertThat(ids(body.path("quotes"))).containsExactly("harbour", "summit", "northwind", "beacon");
        assertThat(body.path("noQuote")).isEmpty();
    }

    @Test
    void theLoadingIsAddedToTheStandardPrice() {
        ENGINE.decides("northwind", "ACCEPT", 25, "12.50", "High blood pressure: +25%");
        ENGINE.decides("summit", "ACCEPT", 125, "18.00");
        ENGINE.decides("harbour", "ACCEPT", 50, "20.00");

        JsonNode quotes = compare().path("quotes");

        assertThat(find(quotes, "northwind").path("monthlyPremium").decimalValue())
                .as("12.50 + 25%% = 15.625, rounded half up to the penny").isEqualByComparingTo("15.63");
        assertThat(find(quotes, "summit").path("monthlyPremium").decimalValue())
                .as("18.00 + 125%%").isEqualByComparingTo("40.50");
        assertThat(find(quotes, "harbour").path("monthlyPremium").decimalValue())
                .as("20.00 + 50%%").isEqualByComparingTo("30.00");
        assertThat(find(quotes, "beacon").path("monthlyPremium").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(find(quotes, "northwind").path("loadingPercent").asInt()).isEqualTo(25);
        assertThat(find(quotes, "northwind").path("reasons").get(0).asText()).isEqualTo("High blood pressure: +25%");
    }

    @Test
    void sortingUsesThePriceAfterTheLoading() {
        ENGINE.decides("northwind", "ACCEPT", 100, "10.00");
        ENGINE.decides("harbour", "ACCEPT", 0, "15.00");

        JsonNode quotes = compare().path("quotes");

        assertThat(ids(quotes).indexOf("harbour")).isLessThan(ids(quotes).indexOf("northwind"));
    }

    @Test
    void declinedAndPostponedInsurersAreListedWithTheirReasons() {
        ENGINE.decides("beacon", "DECLINE", 0, null, "Type 2 diabetes: we cannot offer cover");
        ENGINE.decides("summit", "POSTPONE", 0, null, "Cancer in the last 5 years: apply again later");

        JsonNode body = compare();

        assertThat(ids(body.path("quotes"))).containsExactlyInAnyOrder("northwind", "harbour");
        assertThat(ids(body.path("noQuote"))).containsExactlyInAnyOrder("beacon", "summit");
        JsonNode beacon = find(body.path("noQuote"), "beacon");
        assertThat(beacon.path("outcome").asText()).isEqualTo("DECLINE");
        assertThat(beacon.path("insurerName").asText()).isEqualTo("Beacon Assurance");
        assertThat(beacon.path("reasons").get(0).asText()).isEqualTo("Type 2 diabetes: we cannot offer cover");
        assertThat(find(body.path("noQuote"), "summit").path("outcome").asText()).isEqualTo("POSTPONE");
    }

    @Test
    void referredInsurersComeAfterTheFirmPricesAndNeedMedicalEvidence() {
        ENGINE.decides("northwind", "ACCEPT", 0, "14.00");
        ENGINE.decides("harbour", "REFER", 0, "9.00", "Type 2 diabetes: we need a report from the applicant's GP");
        ENGINE.decides("beacon", "ACCEPT", 0, "12.00");
        ENGINE.decides("summit", "DECLINE", 0, null, "No");

        JsonNode quotes = compare().path("quotes");

        assertThat(ids(quotes)).containsExactly("beacon", "northwind", "harbour");
        JsonNode harbour = find(quotes, "harbour");
        assertThat(harbour.path("needsMedicalEvidence").asBoolean()).isTrue();
        assertThat(harbour.path("outcome").asText()).isEqualTo("REFER");
        assertThat(harbour.path("monthlyPremium").decimalValue()).isEqualByComparingTo("9.00");
        assertThat(find(quotes, "beacon").path("needsMedicalEvidence").asBoolean()).isFalse();
    }
}
