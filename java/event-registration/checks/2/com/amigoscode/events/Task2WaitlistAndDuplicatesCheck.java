package com.amigoscode.events;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 2: Waitlist and Duplicate Prevention. Run with: ./mvnw test -Dcheck=2 */
class Task2WaitlistAndDuplicatesCheck {

    EventRegistration registration;

    @BeforeEach
    void setUp() {
        registration = new EventRegistration();
    }

    int register(String eventId, String participantId) {
        return registration.registerParticipant(eventId, participantId, participantId + "@example.com", "BEGINNER");
    }

    @Test
    void participantsAfterCapacityGetOneBasedWaitlistPositionsInArrivalOrder() {
        registration.addEvent("java-101", "WORKSHOP", 2, "");
        register("java-101", "alice");
        register("java-101", "bob");

        assertThat(register("java-101", "carol")).isEqualTo(1);
        assertThat(register("java-101", "dave")).isEqualTo(2);
        assertThat(register("java-101", "erin")).isEqualTo(3);
    }

    @Test
    void waitlistedParticipantsMustStillMeetEveryRequirement() {
        registration.addEvent("java-101", "WORKSHOP", 1, "business_email,skill_level:ADVANCED");
        registration.registerParticipant("java-101", "alice", "alice@acme.com", "ADVANCED");

        assertThat(registration.registerParticipant("java-101", "bob", "bob@gmail.com", "ADVANCED")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "carol", "carol@acme.com", "BEGINNER")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "dave", "not-an-email", "ADVANCED")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "erin", "erin@acme.com", "ADVANCED")).isEqualTo(1);
    }

    @Test
    void aRegisteredParticipantCannotRegisterAgain() {
        registration.addEvent("java-101", "WORKSHOP", 2, "");
        register("java-101", "alice");

        assertThat(register("java-101", "alice")).isEqualTo(-1);

        // Alice's repeat did not take the second place.
        assertThat(register("java-101", "bob")).isZero();
        assertThat(register("java-101", "carol")).isEqualTo(1);
    }

    @Test
    void aWaitlistedParticipantCannotJoinTheWaitlistAgain() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        register("java-101", "alice");
        assertThat(register("java-101", "bob")).isEqualTo(1);

        assertThat(register("java-101", "bob")).isEqualTo(-1);

        // Bob's repeat did not move him or add a second entry.
        assertThat(register("java-101", "carol")).isEqualTo(2);
    }

    @Test
    void aDuplicateIsRejectedEvenWithDifferentDetails() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        registration.registerParticipant("java-101", "alice", "alice@example.com", "BEGINNER");

        assertThat(registration.registerParticipant("java-101", "alice", "alice@acme.com", "ADVANCED")).isEqualTo(-1);
        assertThat(register("java-101", "bob")).isEqualTo(1);
    }

    @Test
    void theSameParticipantMayRegisterForDifferentEvents() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        registration.addEvent("kafka-201", "TALK", 1, "");
        registration.addEvent("k8s-301", "LAB", 1, "");
        register("k8s-301", "bob");

        assertThat(register("java-101", "alice")).isZero();
        assertThat(register("kafka-201", "alice")).isZero();
        assertThat(register("k8s-301", "alice")).isEqualTo(1);
    }

    @Test
    void eachEventHasItsOwnWaitlist() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        registration.addEvent("kafka-201", "TALK", 1, "");
        register("java-101", "alice");
        register("kafka-201", "alice");

        assertThat(register("java-101", "bob")).isEqualTo(1);
        assertThat(register("java-101", "carol")).isEqualTo(2);
        assertThat(register("kafka-201", "carol")).isEqualTo(1);
    }
}
