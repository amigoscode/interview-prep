package com.amigoscode.interview;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 10: switching the curfew rule on is configuration only; the service needs no change. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "flight.rules.night-curfew.enabled=true")
class Task10NightCurfewApiTest {

    @Value("${local.server.port}")
    int port;

    @Test
    void aTakeOffAt0200BreaksTheCurfew() {
        FlightApi.Response response = new FlightApi(port).assess(FlightApi.flight().at("02:00"));

        assertThat(response.feasible()).isFalse();
        assertThat(response.<List<String>>read("$.violations[*].code")).containsExactly("TAKE_OFF_DURING_NIGHT_CURFEW");
        assertThat(response.feedback()).containsExactly("No take-offs between 23:00 and 05:00; this flight takes off at 02:00.");
    }

    @Test
    void aDaytimeTakeOffIsUnaffected() {
        assertThat(new FlightApi(port).assess(FlightApi.flight().at("12:00")).feasible()).isTrue();
    }
}
