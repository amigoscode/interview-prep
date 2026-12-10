package com.amigoscode.events;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 3: Cancellation and Promotion. Run with: ./mvnw test -Dcheck=3
 *
 * <p>Who was promoted is only visible through findRegisteredEvents, which is Task 4. These checks
 * watch the counts instead: a full event hands out waitlist positions, a free place hands out 0.
 * The Task 4 checks confirm who was promoted.
 */
class Task3CancellationAndPromotionCheck {

    EventRegistration registration;

    @BeforeEach
    void setUp() {
        registration = new EventRegistration();
        registration.addEvent("java-101", "WORKSHOP", 2, "");
        register("java-101", "alice");   // confirmed
        register("java-101", "bob");     // confirmed
        register("java-101", "carol");   // waitlist 1
        register("java-101", "dave");    // waitlist 2
    }

    int register(String eventId, String participantId) {
        return registration.registerParticipant(eventId, participantId, participantId + "@example.com", "BEGINNER");
    }

    @Test
    void cancellingAConfirmedParticipantReturnsTrue() {
        assertThat(registration.cancelRegistration("java-101", "alice")).isTrue();
    }

    @Test
    void cancellingAWaitlistedParticipantReturnsTrue() {
        assertThat(registration.cancelRegistration("java-101", "dave")).isTrue();
    }

    @Test
    void unknownEventOrParticipantReturnsFalse() {
        assertThat(registration.cancelRegistration("no-such-event", "alice")).isFalse();
        assertThat(registration.cancelRegistration("java-101", "zoe")).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void blankIdsReturnFalse(String blank) {
        assertThat(registration.cancelRegistration(blank, "alice")).isFalse();
        assertThat(registration.cancelRegistration("java-101", blank)).isFalse();
    }

    @Test
    void aParticipantOfAnotherEventIsUnknownHere() {
        registration.addEvent("kafka-201", "TALK", 1, "");
        register("kafka-201", "zoe");

        assertThat(registration.cancelRegistration("java-101", "zoe")).isFalse();
        assertThat(registration.cancelRegistration("kafka-201", "zoe")).isTrue();
    }

    @Test
    void cancellingAConfirmedPlacePromotesSomeoneImmediately() {
        registration.cancelRegistration("java-101", "alice");

        // The freed place was taken at once: the event is full and one person is still waiting.
        assertThat(register("java-101", "erin")).isEqualTo(2);
    }

    @Test
    void promotionLeavesTheEventAtCapacityUntilTheWaitlistRunsOut() {
        registration.cancelRegistration("java-101", "alice");   // carol promoted, dave 1
        registration.cancelRegistration("java-101", "bob");     // dave promoted, nobody waiting

        assertThat(register("java-101", "erin")).isEqualTo(1);  // still full

        registration.cancelRegistration("java-101", "carol");   // erin promoted
        registration.cancelRegistration("java-101", "dave");    // nobody to promote

        assertThat(register("java-101", "frank")).isZero();     // the one free place
        assertThat(register("java-101", "grace")).isEqualTo(1);
    }

    @Test
    void aPromotedParticipantLeavesTheWaitlist() {
        registration.cancelRegistration("java-101", "alice");   // carol promoted, dave 1

        // Cancelling carol now frees a confirmed place, so dave is promoted and nobody waits.
        assertThat(registration.cancelRegistration("java-101", "carol")).isTrue();
        assertThat(register("java-101", "erin")).isEqualTo(1);
    }

    @Test
    void aPromotedParticipantIsNowRegisteredAndCannotRegisterAgain() {
        registration.cancelRegistration("java-101", "alice");

        assertThat(register("java-101", "carol")).isEqualTo(-1);
    }

    @Test
    void withNoWaitlistCancellationSimplyFreesOnePlace() {
        registration.addEvent("kafka-201", "TALK", 2, "");
        register("kafka-201", "alice");
        register("kafka-201", "bob");

        assertThat(registration.cancelRegistration("kafka-201", "alice")).isTrue();

        assertThat(register("kafka-201", "carol")).isZero();
        assertThat(register("kafka-201", "dave")).isEqualTo(1);
    }

    @Test
    void cancellingAWaitlistedParticipantClosesTheGap() {
        register("java-101", "erin");                           // waitlist 3

        assertThat(registration.cancelRegistration("java-101", "carol")).isTrue();

        // dave is now 1 and erin 2, so the next arrival is 3, not 4.
        assertThat(register("java-101", "frank")).isEqualTo(3);
    }

    @Test
    void cancellingAWaitlistedParticipantDoesNotPromoteAnyone() {
        registration.cancelRegistration("java-101", "carol");

        // Still exactly full with dave waiting: the next arrival is 2, not 1 or 0.
        assertThat(register("java-101", "erin")).isEqualTo(2);
    }

    @Test
    void aSecondCancellationOfTheSameParticipantReturnsFalse() {
        assertThat(registration.cancelRegistration("java-101", "alice")).isTrue();
        assertThat(registration.cancelRegistration("java-101", "alice")).isFalse();

        assertThat(registration.cancelRegistration("java-101", "dave")).isTrue();
        assertThat(registration.cancelRegistration("java-101", "dave")).isFalse();
    }

    @Test
    void aSecondCancellationDoesNotPromoteAgain() {
        registration.cancelRegistration("java-101", "alice");  // carol promoted, dave 1
        registration.cancelRegistration("java-101", "alice");  // no-op

        assertThat(register("java-101", "erin")).isEqualTo(2);
    }

    @Test
    void promotionKeepsTheRequirementsTheParticipantWasCheckedAgainst() {
        registration.addEvent("k8s-301", "LAB", 1, "business_email,skill_level:ADVANCED");
        registration.registerParticipant("k8s-301", "kim", "kim@acme.com", "ADVANCED");
        assertThat(registration.registerParticipant("k8s-301", "lee", "lee@acme.com", "ADVANCED")).isEqualTo(1);

        registration.cancelRegistration("k8s-301", "kim");

        // lee took the place without being asked for details again.
        assertThat(registration.registerParticipant("k8s-301", "max", "max@acme.com", "ADVANCED")).isEqualTo(1);
        assertThat(registration.cancelRegistration("k8s-301", "lee")).isTrue();
        assertThat(registration.registerParticipant("k8s-301", "nia", "nia@acme.com", "ADVANCED")).isEqualTo(1);
    }

    @Test
    void aCancelledParticipantMayRegisterAgainAndJoinsTheBackOfTheQueue() {
        registration.cancelRegistration("java-101", "alice");  // carol promoted, dave 1

        assertThat(register("java-101", "alice")).isEqualTo(2);
    }

    @Test
    void cancellingEveryoneEmptiesTheEvent() {
        for (String participant : new String[]{"alice", "bob", "carol", "dave"}) {
            assertThat(registration.cancelRegistration("java-101", participant)).isTrue();
        }
        assertThat(register("java-101", "zoe")).isZero();
        assertThat(register("java-101", "yan")).isZero();
        assertThat(register("java-101", "xi")).isEqualTo(1);
    }
}
