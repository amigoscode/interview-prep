package com.amigoscode.ratelimit.demo;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * The demo's clock, shared by every instance it starts. It only moves when the demo moves it: "one
 * minute later" takes no time, and every run prints the same times.
 */
final class DemoClock extends Clock {

    /** 12:00:00 UTC on 1 January 2026. */
    static final Instant NOON = Instant.parse("2026-01-01T12:00:00Z");

    private volatile Instant now = NOON;

    void at(long secondsAfterNoon) {
        now = NOON.plusSeconds(secondsAfterNoon);
    }

    void advance(Duration duration) {
        now = now.plus(duration);
    }

    /** The time of day, for printing: 12:00:59. */
    String time() {
        return DateTimeFormatter.ofPattern("HH:mm:ss").format(LocalTime.ofInstant(now, ZoneOffset.UTC));
    }

    @Override
    public Instant instant() {
        return now;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }
}
