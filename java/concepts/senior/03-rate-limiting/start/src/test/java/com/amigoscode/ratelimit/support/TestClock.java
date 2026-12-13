package com.amigoscode.ratelimit.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock that only moves when a test moves it. No test ever sleeps to cross a window. */
public final class TestClock extends Clock {

    /** 12:00:00 UTC on 1 January 2026: a minute starts exactly here. */
    public static final Instant NOON = Instant.parse("2026-01-01T12:00:00Z");

    private volatile Instant now = NOON;

    public void set(Instant instant) {
        now = instant;
    }

    /** Sets the clock to NOON plus {@code seconds}, for example at(59) is 12:00:59. */
    public void at(long seconds) {
        now = NOON.plusSeconds(seconds);
    }

    public void advance(Duration duration) {
        now = now.plus(duration);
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
