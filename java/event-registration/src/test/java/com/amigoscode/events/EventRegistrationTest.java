package com.amigoscode.events;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class EventRegistrationTest {

    EventRegistration registration;

    @BeforeEach
    void setUp() {
        registration = new EventRegistration();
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

    int register(String eventId, String participantId) {
        return registration.registerParticipant(eventId, participantId, participantId + "@example.com", "BEGINNER");
    }

    @Nested
    class Task1EventsAndValidRegistration {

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

    @Nested
    class Task2WaitlistAndDuplicates {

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

    /**
     * Who was promoted is only visible through findRegisteredEvents (Task 4), so these tests watch
     * the counts instead: a full event hands out waitlist positions, a free place hands out 0.
     * Task4RegisteredEventsLookup checks who.
     */
    @Nested
    class Task3CancellationAndPromotion {

        @BeforeEach
        void fullEventWithAWaitlist() {
            registration.addEvent("java-101", "WORKSHOP", 2, "");
            register("java-101", "alice");   // confirmed
            register("java-101", "bob");     // confirmed
            register("java-101", "carol");   // waitlist 1
            register("java-101", "dave");    // waitlist 2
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

    @Nested
    class Task4RegisteredEventsLookup {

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

    /**
     * Rules the brief leaves open. These are this solution's choices, written down in SOLUTION.md.
     * The official checks leave them out, because another answer is defensible.
     */
    @Nested
    class Interpretations {

        @Test
        void nullRequirementsAreInvalidNotTheSameAsNone() {
            assertThat(registration.addEvent("java-101", "WORKSHOP", 2, null)).isFalse();
        }

        @Test
        void requirementTokensAreTrimmed() {
            assertThat(registration.addEvent("java-101", "WORKSHOP", 2, " business_email , skill_level:BEGINNER ")).isTrue();
            assertThat(registration.registerParticipant("java-101", "a", "a@gmail.com", "BEGINNER")).isEqualTo(-1);
            assertThat(registration.registerParticipant("java-101", "b", "b@acme.com", "BEGINNER")).isZero();
        }

        @Test
        void aBlankRequirementsStringIsMalformed() {
            assertThat(registration.addEvent("java-101", "WORKSHOP", 2, " ")).isFalse();
        }

        @Test
        void requirementNamesAndLevelsAreCaseSensitive() {
            assertThat(registration.addEvent("a", "WORKSHOP", 2, "BUSINESS_EMAIL")).isFalse();
            assertThat(registration.addEvent("b", "WORKSHOP", 2, "skill_level:beginner")).isFalse();
            assertThat(registration.addEvent("c", "WORKSHOP", 2, "Skill_Level:BEGINNER")).isFalse();
        }

        @Test
        void participantSkillLevelIsCaseSensitive() {
            registration.addEvent("java-101", "WORKSHOP", 2, "");
            assertThat(registration.registerParticipant("java-101", "alice", "alice@example.com", "beginner")).isEqualTo(-1);
        }

        @Test
        void twoDifferentSkillLevelsAreRejectedBecauseNoOneCouldMeetThem() {
            assertThat(registration.addEvent("java-101", "WORKSHOP", 2, "skill_level:BEGINNER,skill_level:ADVANCED")).isFalse();
        }

        @Test
        void repeatingTheSameRequirementIsHarmless() {
            assertThat(registration.addEvent("java-101", "WORKSHOP", 2, "business_email,business_email")).isTrue();
            assertThat(registration.addEvent("kafka-201", "TALK", 2, "skill_level:ADVANCED,skill_level:ADVANCED")).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"alice@localhost", "alice@.example.com", "alice@example.com.", "alice@example..com",
                ".alice@example.com", "alice.@example.com", "al..ice@example.com"})
        void emailNeedsADottedDomainAndNoEmptyDotSegments(String email) {
            registration.addEvent("java-101", "WORKSHOP", 2, "");
            assertThat(registration.registerParticipant("java-101", "alice", email, "BEGINNER")).isEqualTo(-1);
        }

        @ParameterizedTest
        @ValueSource(strings = {"alice@icloud.com", "alice@aol.com", "alice@protonmail.com", "alice@live.com"})
        void businessEmailAlsoRejectsOtherWellKnownPersonalProviders(String email) {
            registration.addEvent("java-101", "WORKSHOP", 2, "business_email");
            assertThat(registration.registerParticipant("java-101", "alice", email, "BEGINNER")).isEqualTo(-1);
        }

        @Test
        void aSubdomainOfAPersonalProviderIsNotOnTheList() {
            registration.addEvent("java-101", "WORKSHOP", 2, "business_email");
            assertThat(registration.registerParticipant("java-101", "alice", "alice@corp.gmail.com", "BEGINNER")).isZero();
        }

        @Test
        void idsAreNotTrimmedSoPaddedIdsAreDifferentIds() {
            registration.addEvent("java-101", "WORKSHOP", 2, "");
            assertThat(registration.addEvent(" java-101", "WORKSHOP", 2, "")).isTrue();
            assertThat(register("java-101 ", "alice")).isEqualTo(-1);
        }
    }
}
