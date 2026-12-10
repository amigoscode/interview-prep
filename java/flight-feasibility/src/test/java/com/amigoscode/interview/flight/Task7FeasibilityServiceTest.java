package com.amigoscode.interview.flight;

import com.amigoscode.interview.flight.rule.AssessedFlight;
import com.amigoscode.interview.flight.rule.FeasibilityRule;
import com.amigoscode.interview.flight.rule.RuleViolation;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Tasks 3 and 7: the service runs whatever rules it is given, reports every violation in rule
 * order, and works the distance out once. No Spring, no concrete rules.
 */
class Task7FeasibilityServiceTest {

    static final FlightPlan BARCELONA_TO_LONDON = new FlightPlan("IB2570", LocalTime.of(10, 30), 180,
            new Coordinates(41.3851, 2.1734), new Coordinates(51.5074, -0.1278));

    static FeasibilityRule failsWith(String... codes) {
        return flight -> Arrays.stream(codes).map(RuleViolation::of).toList();
    }

    @Test
    void withNoBrokenRulesTheFlightIsFeasible() {
        FeasibilityService service = new FeasibilityService(new HaversineDistanceCalculator(),
                List.of(failsWith(), failsWith()));

        FeasibilityAssessment assessment = service.assess(BARCELONA_TO_LONDON);

        assertThat(assessment.feasible()).isTrue();
        assertThat(assessment.violations()).isEmpty();
    }

    @Test
    void withNoRulesAtAllTheFlightIsFeasible() {
        assertThat(new FeasibilityService(new HaversineDistanceCalculator(), List.of())
                .assess(BARCELONA_TO_LONDON).feasible()).isTrue();
    }

    @Test
    void everyViolationOfEveryRuleIsReportedInRuleOrder() {
        FeasibilityService service = new FeasibilityService(new HaversineDistanceCalculator(),
                List.of(failsWith("A"), failsWith(), failsWith("B", "C"), failsWith("D")));

        FeasibilityAssessment assessment = service.assess(BARCELONA_TO_LONDON);

        assertThat(assessment.feasible()).isFalse();
        assertThat(assessment.violations()).extracting(RuleViolation::code).containsExactly("A", "B", "C", "D");
    }

    @Test
    void theDistanceIsWorkedOutOnceAndEveryRuleSeesTheSameFacts() {
        AtomicInteger calculations = new AtomicInteger();
        HaversineDistanceCalculator countingCalculator = new HaversineDistanceCalculator() {
            @Override
            public double distanceKm(Coordinates from, Coordinates to) {
                calculations.incrementAndGet();
                return super.distanceKm(from, to);
            }
        };
        List<AssessedFlight> seen = new ArrayList<>();
        FeasibilityRule recording = flight -> {
            seen.add(flight);
            return List.of();
        };

        new FeasibilityService(countingCalculator, List.of(recording, recording, recording)).assess(BARCELONA_TO_LONDON);

        assertThat(calculations).hasValue(1);
        assertThat(seen).hasSize(3).containsOnly(seen.getFirst());
        assertThat(seen.getFirst().distanceKm()).isCloseTo(1_139.1, within(0.5));
        assertThat(seen.getFirst().westbound()).isTrue();
    }
}
