package com.amigoscode.events;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 4: Registered Events Lookup. Run with: ./mvnw test -Dcheck=4 */
class Task4RegisteredEventsLookupCheck {

    EventRegistration registration;

    @BeforeEach
    void setUp() {
        registration = new EventRegistration();
    }

    int register(String eventId, String participantId) {
        return registration.registerParticipant(eventId, participantId, participantId + "@example.com", "BEGINNER");
    }

    @Test
    void aConfirmedCancellationPromotesTheOldestWaitlistedParticipant() {
        registration.addEvent("java-101", "WORKSHOP", 2, "");
        for (String participant : new String[]{"alice", "bob", "carol", "dave", "erin"}) {
            register("java-101", participant);
        }

        registration.cancelRegistration("java-101", "alice");

        assertThat(registration.findRegisteredEvents("carol")).containsExactly("java-101");
        assertThat(registration.findRegisteredEvents("dave")).isEmpty();
        assertThat(registration.findRegisteredEvents("erin")).isEmpty();

        registration.cancelRegistration("java-101", "bob");

        assertThat(registration.findRegisteredEvents("dave")).containsExactly("java-101");
        assertThat(registration.findRegisteredEvents("erin")).isEmpty();
    }

    @Test
    void cancellingAWaitlistedParticipantKeepsTheOthersInOrder() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        for (String participant : new String[]{"alice", "bob", "carol", "dave"}) {
            register("java-101", participant);                 // bob 1, carol 2, dave 3
        }
        registration.cancelRegistration("java-101", "carol");  // bob 1, dave 2

        assertThat(registration.findRegisteredEvents("bob")).isEmpty();

        registration.cancelRegistration("java-101", "alice");  // bob promoted
        assertThat(registration.findRegisteredEvents("bob")).containsExactly("java-101");
        assertThat(registration.findRegisteredEvents("dave")).isEmpty();

        registration.cancelRegistration("java-101", "bob");    // dave promoted
        assertThat(registration.findRegisteredEvents("dave")).containsExactly("java-101");
    }

    @Test
    void aPromotedParticipantKeepsTheirOtherEvents() {
        registration.addEvent("k8s-301", "LAB", 1, "business_email,skill_level:ADVANCED");
        registration.addEvent("aws-100", "TALK", 1, "");
        registration.registerParticipant("k8s-301", "kim", "kim@acme.com", "ADVANCED");
        registration.registerParticipant("k8s-301", "lee", "lee@acme.com", "ADVANCED");
        register("aws-100", "lee");

        registration.cancelRegistration("k8s-301", "kim");

        assertThat(registration.findRegisteredEvents("lee")).containsExactly("aws-100", "k8s-301");
        assertThat(registration.findRegisteredEvents("kim")).isEmpty();
    }

    @Test
    void returnsConfirmedEventsSortedByEventId() {
        for (String eventId : new String[]{"kafka-201", "java-101", "spring-301", "aws-100"}) {
            registration.addEvent(eventId, "WORKSHOP", 2, "");
            register(eventId, "alice");
        }

        assertThat(registration.findRegisteredEvents("alice"))
                .containsExactly("aws-100", "java-101", "kafka-201", "spring-301");
    }

    @Test
    void sortsInNaturalLexicographicOrder() {
        for (String eventId : new String[]{"event-2", "event-10", "Zeta", "alpha", "event-1"}) {
            registration.addEvent(eventId, "WORKSHOP", 2, "");
            register(eventId, "alice");
        }

        // String.compareTo: uppercase before lowercase, "10" before "2".
        assertThat(registration.findRegisteredEvents("alice"))
                .containsExactly("Zeta", "alpha", "event-1", "event-10", "event-2");
    }

    @Test
    void includesEventsTheParticipantWasPromotedInto() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        registration.addEvent("kafka-201", "TALK", 1, "");
        register("java-101", "alice");
        register("java-101", "bob");
        register("kafka-201", "bob");

        registration.cancelRegistration("java-101", "alice");

        assertThat(registration.findRegisteredEvents("bob")).containsExactly("java-101", "kafka-201");
    }

    @Test
    void excludesWaitlistedOnlyEvents() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        registration.addEvent("kafka-201", "TALK", 1, "");
        register("java-101", "alice");
        register("java-101", "bob");
        register("kafka-201", "bob");

        assertThat(registration.findRegisteredEvents("bob")).containsExactly("kafka-201");
    }

    @Test
    void excludesCancelledRegistrations() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        registration.addEvent("kafka-201", "TALK", 1, "");
        register("java-101", "alice");
        register("kafka-201", "alice");

        registration.cancelRegistration("java-101", "alice");

        assertThat(registration.findRegisteredEvents("alice")).containsExactly("kafka-201");
    }

    @Test
    void returnsAnEmptyArrayForAnUnknownParticipant() {
        assertThat(registration.findRegisteredEvents("nobody")).isNotNull().isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void returnsAnEmptyArrayForABlankParticipantId(String participantId) {
        assertThat(registration.findRegisteredEvents(participantId)).isNotNull().isEmpty();
    }

    @Test
    void returnsAnEmptyArrayForAParticipantWithOnlyWaitlistedOrCancelledEvents() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        registration.addEvent("kafka-201", "TALK", 1, "");
        register("java-101", "alice");
        register("java-101", "bob");                  // waitlisted
        register("kafka-201", "bob");
        registration.cancelRegistration("kafka-201", "bob");

        assertThat(registration.findRegisteredEvents("bob")).isNotNull().isEmpty();
    }

    @Test
    void theReturnedArrayIsACopy() {
        registration.addEvent("java-101", "WORKSHOP", 1, "");
        register("java-101", "alice");

        String[] first = registration.findRegisteredEvents("alice");
        first[0] = "tampered";

        assertThat(registration.findRegisteredEvents("alice")).containsExactly("java-101");
    }
}
