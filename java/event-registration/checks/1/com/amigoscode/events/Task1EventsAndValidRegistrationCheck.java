package com.amigoscode.events;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 1: Events and Valid Registration. Run with: ./mvnw test -Dcheck=1 */
class Task1EventsAndValidRegistrationCheck {

    EventRegistration registration;

    @BeforeEach
    void setUp() {
        registration = new EventRegistration();
    }

    int register(String eventId, String participantId) {
        return registration.registerParticipant(eventId, participantId, participantId + "@example.com", "BEGINNER");
    }

    @Test
    void projectIsWiredUp() {
        assertThat(EventRegistration.class).isNotNull();
    }

    @Test
    void createsAnEventAndRegistersAParticipant() {
        assertThat(registration.addEvent("java-101", "WORKSHOP", 2, "")).isTrue();
        assertThat(registration.registerParticipant(
                "java-101", "alice", "alice@example.com", "BEGINNER")).isZero();
    }

    @Test
    void addEventReturnsTrueForANewValidEvent() {
        assertThat(registration.addEvent("java-101", "WORKSHOP", 2, "")).isTrue();
        assertThat(registration.addEvent("kafka-201", "TALK", 1, "business_email")).isTrue();
        assertThat(registration.addEvent("k8s-301", "LAB", 5, "business_email,skill_level:ADVANCED")).isTrue();
    }

    @Test
    void rejectsADuplicateEventIdAndKeepsTheOriginal() {
        assertThat(registration.addEvent("java-101", "WORKSHOP", 2, "")).isTrue();

        assertThat(registration.addEvent("java-101", "TALK", 1, "business_email,skill_level:ADVANCED")).isFalse();

        // The original (capacity 2, no requirements) is still the one in force.
        assertThat(registration.registerParticipant("java-101", "alice", "alice@gmail.com", "BEGINNER")).isZero();
        assertThat(registration.registerParticipant("java-101", "bob", "bob@gmail.com", "BEGINNER")).isZero();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsABlankEventId(String eventId) {
        assertThat(registration.addEvent(eventId, "WORKSHOP", 2, "")).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsABlankEventType(String eventType) {
        assertThat(registration.addEvent("java-101", eventType, 2, "")).isFalse();
        assertThat(register("java-101", "alice")).isEqualTo(-1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsACapacityThatIsNotPositive(int capacity) {
        assertThat(registration.addEvent("java-101", "WORKSHOP", capacity, "")).isFalse();
        assertThat(register("java-101", "alice")).isEqualTo(-1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "vip",                                   // unknown requirement
            "business_email,vip",                    // one bad token spoils the lot
            "skill_level:EXPERT",                    // unsupported level
            "skill_level:",                          // missing level
            "skill_level",                           // missing separator and level
            "business_email,",                       // trailing empty token
            ",business_email",                       // leading empty token
            "business_email,,skill_level:BEGINNER",  // empty token in the middle
            ","
    })
    void rejectsMalformedRequirements(String requirements) {
        assertThat(registration.addEvent("java-101", "WORKSHOP", 2, requirements)).isFalse();
        assertThat(register("java-101", "alice")).isEqualTo(-1);
    }

    @Test
    void aRejectedEventCanStillBeAddedLaterWithValidParameters() {
        assertThat(registration.addEvent("java-101", "WORKSHOP", 0, "")).isFalse();
        assertThat(registration.addEvent("java-101", "WORKSHOP", 1, "")).isTrue();
    }

    @Test
    void noRequirementsLetsAnyWellFormedParticipantRegister() {
        registration.addEvent("java-101", "WORKSHOP", 3, "");

        assertThat(registration.registerParticipant("java-101", "alice", "alice@gmail.com", "BEGINNER")).isZero();
        assertThat(registration.registerParticipant("java-101", "bob", "bob@acme.io", "INTERMEDIATE")).isZero();
        assertThat(registration.registerParticipant("java-101", "carol", "carol@yahoo.com", "ADVANCED")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"alice@acme.com", "alice.smith@eng.acme.co.uk", "alice+events@acme.io"})
    void businessEmailAcceptsACompanyDomain(String email) {
        registration.addEvent("java-101", "WORKSHOP", 2, "business_email");
        assertThat(registration.registerParticipant("java-101", "alice", email, "BEGINNER")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"alice@gmail.com", "alice@yahoo.com", "alice@hotmail.com", "alice@outlook.com"})
    void businessEmailRejectsCommonPersonalProviders(String email) {
        registration.addEvent("java-101", "WORKSHOP", 2, "business_email");
        assertThat(registration.registerParticipant("java-101", "alice", email, "BEGINNER")).isEqualTo(-1);
    }

    /** Domains are case-insensitive: ALICE@GMAIL.COM is still a Gmail address. */
    @Test
    void businessEmailIgnoresTheCaseOfThePersonalDomain() {
        registration.addEvent("java-101", "WORKSHOP", 2, "business_email");
        assertThat(registration.registerParticipant("java-101", "alice", "ALICE@GMAIL.COM", "BEGINNER")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "bob", "bob@Outlook.com", "BEGINNER")).isEqualTo(-1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BEGINNER", "INTERMEDIATE", "ADVANCED"})
    void skillLevelRequirementAcceptsAnExactMatch(String level) {
        registration.addEvent("java-101", "WORKSHOP", 2, "skill_level:" + level);
        assertThat(registration.registerParticipant("java-101", "alice", "alice@example.com", level)).isZero();
    }

    @Test
    void skillLevelRequirementRejectsEveryOtherLevel() {
        registration.addEvent("java-101", "WORKSHOP", 5, "skill_level:INTERMEDIATE");

        assertThat(registration.registerParticipant("java-101", "alice", "alice@example.com", "BEGINNER")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "bob", "bob@example.com", "ADVANCED")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "carol", "carol@example.com", "INTERMEDIATE")).isZero();
    }

    @Test
    void everyRequirementInTheListMustPass() {
        registration.addEvent("java-101", "WORKSHOP", 5, "business_email,skill_level:INTERMEDIATE");

        assertThat(registration.registerParticipant("java-101", "a", "a@gmail.com", "INTERMEDIATE")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "b", "b@acme.com", "BEGINNER")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "c", "c@gmail.com", "ADVANCED")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "d", "d@acme.com", "INTERMEDIATE")).isZero();
    }

    @Test
    void requirementOrderDoesNotMatter() {
        registration.addEvent("java-101", "WORKSHOP", 5, "skill_level:ADVANCED,business_email");

        assertThat(registration.registerParticipant("java-101", "a", "a@gmail.com", "ADVANCED")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "b", "b@acme.com", "BEGINNER")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "c", "c@acme.com", "ADVANCED")).isZero();
    }

    @Test
    void rejectsAnUnknownEvent() {
        assertThat(register("no-such-event", "alice")).isEqualTo(-1);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsABlankEventIdOnRegistration(String eventId) {
        registration.addEvent("java-101", "WORKSHOP", 2, "");
        assertThat(registration.registerParticipant(eventId, "alice", "alice@example.com", "BEGINNER")).isEqualTo(-1);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsABlankParticipantId(String participantId) {
        registration.addEvent("java-101", "WORKSHOP", 2, "");
        assertThat(registration.registerParticipant("java-101", participantId, "alice@example.com", "BEGINNER")).isEqualTo(-1);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ", "alice", "alice.example.com", "@example.com", "alice@", "alice@@example.com",
            "alice@exa@mple.com", "alice smith@example.com", "alice@exam ple.com"})
    void rejectsAMalformedEmail(String email) {
        registration.addEvent("java-101", "WORKSHOP", 2, "");
        assertThat(registration.registerParticipant("java-101", "alice", email, "BEGINNER")).isEqualTo(-1);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"EXPERT", "NOVICE", " "})
    void rejectsAnUnsupportedSkillLevel(String skillLevel) {
        registration.addEvent("java-101", "WORKSHOP", 2, "");
        assertThat(registration.registerParticipant("java-101", "alice", "alice@example.com", skillLevel)).isEqualTo(-1);
    }

    @Test
    void aFailedRegistrationTakesNoPlace() {
        registration.addEvent("java-101", "WORKSHOP", 1, "business_email");

        assertThat(registration.registerParticipant("java-101", "alice", "alice@gmail.com", "BEGINNER")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "alice", "not-an-email", "BEGINNER")).isEqualTo(-1);
        assertThat(registration.registerParticipant("java-101", "alice", "alice@acme.com", "EXPERT")).isEqualTo(-1);

        // Alice was never counted, so she can still take the only place.
        assertThat(registration.registerParticipant("java-101", "alice", "alice@acme.com", "BEGINNER")).isZero();
    }

    @Test
    void fillsUpToCapacityWithZeros() {
        registration.addEvent("java-101", "WORKSHOP", 3, "");

        assertThat(register("java-101", "alice")).isZero();
        assertThat(register("java-101", "bob")).isZero();
        assertThat(register("java-101", "carol")).isZero();
    }
}
