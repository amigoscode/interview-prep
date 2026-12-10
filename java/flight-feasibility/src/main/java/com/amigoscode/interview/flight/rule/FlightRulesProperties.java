package com.amigoscode.interview.flight.rule;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.LocalTime;

/**
 * Task 11. The brief's thresholds, bound from {@code flight.rules.*} in application.yml.
 *
 * <p>Bad values fail at startup, not on the first request: the bean constraints below are checked
 * when the properties are bound, and the cross-field checks run in the compact constructors.
 */
@Validated
@ConfigurationProperties("flight.rules")
public record FlightRulesProperties(
        @NotNull @Valid MaxRange maxRange,
        @NotNull @Valid LongDistance longDistance,
        @NotNull @Valid Westbound westbound) {

    /** The brief's values. application.yml holds the same ones; a test keeps the two in step. */
    public static final FlightRulesProperties DEFAULTS = new FlightRulesProperties(
            new MaxRange(150, 12_000, 8_000),
            new LongDistance(9_000, LocalTime.of(6, 0), LocalTime.of(14, 0)),
            new Westbound(LocalTime.of(15, 0), 3_000));

    /**
     * @param passengerThreshold the last passenger count in the small band ("150 or fewer")
     * @param smallAircraftKm    the limit for flights with up to {@code passengerThreshold} passengers
     * @param largeAircraftKm    the limit for flights with more
     */
    public record MaxRange(
            @Positive int passengerThreshold,
            @Positive double smallAircraftKm,
            @Positive double largeAircraftKm) {
    }

    /**
     * @param thresholdKm     the rule applies to flights longer than this
     * @param earliestTakeOff first allowed take-off time, inclusive
     * @param latestTakeOff   last allowed take-off time, inclusive
     */
    public record LongDistance(
            @Positive double thresholdKm,
            @NotNull LocalTime earliestTakeOff,
            @NotNull LocalTime latestTakeOff) {

        public LongDistance {
            if (earliestTakeOff != null && latestTakeOff != null && earliestTakeOff.isAfter(latestTakeOff)) {
                throw new IllegalArgumentException("flight.rules.long-distance.earliest-take-off ("
                        + earliestTakeOff + ") must not be after latest-take-off (" + latestTakeOff + ")");
            }
        }
    }

    /**
     * @param takeOffBefore westbound flights must take off strictly before this time
     * @param maxDistanceKm westbound flights cannot exceed this distance
     */
    public record Westbound(
            @NotNull LocalTime takeOffBefore,
            @Positive double maxDistanceKm) {
    }
}
