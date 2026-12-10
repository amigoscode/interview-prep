package com.amigoscode.interview;

import com.amigoscode.interview.flight.rule.FeasibilityRule;
import com.amigoscode.interview.flight.rule.RuleViolation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 7: a fourth rule is one new bean. Nothing else is registered or edited, and the endpoint
 * reports it, after the brief's rules because of its {@code @Order}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.messages.basename=messages,test-messages")
@Import(Task7ExtensibilityApiTest.ExtraRule.class)
class Task7ExtensibilityApiTest {

    @TestConfiguration
    static class ExtraRule {

        @Bean
        @Order(1_000)
        FeasibilityRule noFlightNumbersStartingWithX() {
            return flight -> flight.plan().flightNumber().startsWith("X")
                    ? List.of(RuleViolation.of("FLIGHT_NUMBER_STARTS_WITH_X", flight.plan().flightNumber()))
                    : List.of();
        }
    }

    @Value("${local.server.port}")
    int port;

    @Test
    void theNewRuleIsPickedUpAndReportedAfterTheOthers() {
        FlightApi.Response response = new FlightApi(port)
                .assess(FlightApi.westbound(FlightApi.KM_2_947).set("flightNumber", "XY123").at("16:00"));

        assertThat(response.feasible()).isFalse();
        assertThat(response.<List<String>>read("$.violations[*].code"))
                .containsExactly("WESTBOUND_TAKE_OFF_TOO_LATE", "FLIGHT_NUMBER_STARTS_WITH_X");
        assertThat(response.feedback().getLast()).isEqualTo("Flight numbers may not start with X: XY123.");
    }

    @Test
    void theOtherRulesAreUnaffected() {
        assertThat(new FlightApi(port).assess(FlightApi.flight()).feasible()).isTrue();
    }
}
