package com.amigoscode.interview.flight.rule;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalTime;
import java.util.List;

/**
 * Task 10, option 1, added as the "live" rule: "No take-offs between 23:00 and 05:00."
 *
 * <p>This is the whole change: one class, no edit to any other rule or to the service. It is off by
 * default ({@code flight.rules.night-curfew.enabled=true} turns it on) so the API still answers the
 * brief as written.
 *
 * <p>The window spans midnight, so the check is {@code OR}, not {@code AND}: no time is both after
 * 23:00 and before 05:00 on the same day. "Between" includes both ends, as in the long-distance rule:
 * 23:00 and 05:00 are inside the curfew.
 */
@Component
@Order(400)
@ConditionalOnProperty(name = "flight.rules.night-curfew.enabled", havingValue = "true")
public class NightCurfewRule implements FeasibilityRule {

    public static final String CODE = "TAKE_OFF_DURING_NIGHT_CURFEW";

    static final LocalTime CURFEW_STARTS = LocalTime.of(23, 0);
    static final LocalTime CURFEW_ENDS = LocalTime.of(5, 0);

    @Override
    public List<RuleViolation> evaluate(AssessedFlight flight) {
        LocalTime time = flight.takeOffTime();
        boolean duringCurfew = !time.isBefore(CURFEW_STARTS) || !time.isAfter(CURFEW_ENDS);
        return duringCurfew
                ? List.of(RuleViolation.of(CODE, CURFEW_STARTS, CURFEW_ENDS, time))
                : List.of();
    }
}
