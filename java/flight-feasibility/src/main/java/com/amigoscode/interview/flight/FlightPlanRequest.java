package com.amigoscode.interview.flight;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.time.LocalTime;

/**
 * The incoming flight plan, as described in the assessment brief.
 *
 * <p>The types are boxed on purpose: a field missing from the JSON arrives as {@code null} and
 * fails {@code @NotNull}. With a primitive {@code double}, a missing latitude would silently become
 * {@code 0.0}, which is a perfectly valid coordinate on the equator (Task 8).
 */
public record FlightPlanRequest(
        @NotBlank
        @Pattern(regexp = "[A-Za-z0-9]{2,8}", message = "must be 2 to 8 letters or digits")
        String flightNumber,

        @NotNull
        LocalTime takeOffTime,

        @NotNull @Positive
        Integer passengers,

        @NotNull @DecimalMin("-90.0") @DecimalMax("90.0")
        Double departureLatitude,

        @NotNull @DecimalMin("-180.0") @DecimalMax("180.0")
        Double departureLongitude,

        @NotNull @DecimalMin("-90.0") @DecimalMax("90.0")
        Double arrivalLatitude,

        @NotNull @DecimalMin("-180.0") @DecimalMax("180.0")
        Double arrivalLongitude) {

    /** Only call this on a validated request. */
    public FlightPlan toFlightPlan() {
        return new FlightPlan(
                flightNumber,
                takeOffTime,
                passengers,
                new Coordinates(departureLatitude, departureLongitude),
                new Coordinates(arrivalLatitude, arrivalLongitude));
    }
}
