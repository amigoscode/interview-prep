package com.amigoscode.tenancy.domain;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class ApplicationStatusTest {

    @ParameterizedTest(name = "{0} -> {1} allowed = {2}")
    @CsvSource({
            "DRAFT,      DRAFT,      false",
            "DRAFT,      SENT,       true",
            "DRAFT,      REFERENCED, false",
            "SENT,       DRAFT,      false",
            "SENT,       SENT,       false",
            "SENT,       REFERENCED, true",
            "REFERENCED, DRAFT,      false",
            "REFERENCED, SENT,       false",
            "REFERENCED, REFERENCED, false"
    })
    void onlyMovesForwardOneStepAtATime(final ApplicationStatus from,
                                        final ApplicationStatus to,
                                        final boolean allowed) {
        assertThat(from.canMoveTo(to)).isEqualTo(allowed);
    }
}
