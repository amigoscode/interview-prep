package com.amigoscode.events;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Event registration with capacity, requirements and a first-in-first-out waitlist.
 *
 * <p>Each event keeps its confirmed participants and its waitlist as separate collections, both
 * keyed by participant id, so the duplicate check is O(1) and the waitlist keeps arrival order.
 * A second index (participant id to confirmed event ids, sorted) answers
 * {@link #findRegisteredEvents} without scanning every event.
 *
 * <p>Every public method is {@code synchronized}: a cancellation and the promotion it triggers are
 * one state transition, and one lock over the whole registry is the simplest way to keep it that
 * way. Fine for one process; see SOLUTION.md for the multi-instance version.
 */
public final class EventRegistration {

    private static final int FAILED = -1;
    private static final int REGISTERED = 0;

    /** Common free personal mail providers. Compared against the lower-cased email domain. */
    private static final Set<String> PERSONAL_EMAIL_DOMAINS = Set.of(
            "gmail.com", "googlemail.com", "yahoo.com", "ymail.com", "hotmail.com", "outlook.com",
            "live.com", "msn.com", "icloud.com", "me.com", "aol.com", "protonmail.com", "proton.me",
            "gmx.com", "mail.com", "yandex.com");

    private static final String BUSINESS_EMAIL = "business_email";
    private static final String SKILL_LEVEL_PREFIX = "skill_level:";

    private final Map<String, Event> events = new HashMap<>();
    private final Map<String, NavigableSet<String>> confirmedEventsByParticipant = new HashMap<>();

    public synchronized boolean addEvent(String eventId, String eventType, int capacity, String requirements) {
        if (isBlank(eventId) || isBlank(eventType) || capacity <= 0) {
            return false;
        }
        Requirements parsed = Requirements.parse(requirements);
        if (parsed == null || events.containsKey(eventId)) {
            return false;
        }
        events.put(eventId, new Event(eventId, eventType, capacity, parsed));
        return true;
    }

    public synchronized int registerParticipant(String eventId, String participantId, String email, String skillLevel) {
        if (isBlank(eventId) || isBlank(participantId)) {
            return FAILED;
        }
        Event event = events.get(eventId);
        if (event == null) {
            return FAILED;
        }
        String domain = emailDomain(email);
        SkillLevel level = SkillLevel.parse(skillLevel);
        if (domain == null || level == null || !event.requirements.allows(domain, level)) {
            return FAILED;
        }
        if (event.contains(participantId)) {
            return FAILED;
        }
        Participant participant = new Participant(participantId, email, level);
        if (event.confirmed.size() < event.capacity) {
            confirm(event, participant);
            return REGISTERED;
        }
        event.waitlist.put(participantId, participant);
        return event.waitlist.size();
    }

    public synchronized boolean cancelRegistration(String eventId, String participantId) {
        if (isBlank(eventId) || isBlank(participantId)) {
            return false;
        }
        Event event = events.get(eventId);
        if (event == null) {
            return false;
        }
        if (event.waitlist.remove(participantId) != null) {
            return true;
        }
        if (event.confirmed.remove(participantId) == null) {
            return false;
        }
        unindex(participantId, eventId);
        promoteFirstWaitlisted(event);
        return true;
    }

    public synchronized String[] findRegisteredEvents(String participantId) {
        if (isBlank(participantId)) {
            return new String[0];
        }
        NavigableSet<String> eventIds = confirmedEventsByParticipant.get(participantId);
        return eventIds == null ? new String[0] : eventIds.toArray(String[]::new);
    }

    private void promoteFirstWaitlisted(Event event) {
        Iterator<Participant> oldestFirst = event.waitlist.values().iterator();
        if (oldestFirst.hasNext()) {
            Participant next = oldestFirst.next();
            oldestFirst.remove();
            confirm(event, next);
        }
    }

    private void confirm(Event event, Participant participant) {
        event.confirmed.put(participant.id(), participant);
        confirmedEventsByParticipant
                .computeIfAbsent(participant.id(), id -> new TreeSet<>())
                .add(event.id);
    }

    private void unindex(String participantId, String eventId) {
        NavigableSet<String> eventIds = confirmedEventsByParticipant.get(participantId);
        if (eventIds != null) {
            eventIds.remove(eventId);
            if (eventIds.isEmpty()) {
                confirmedEventsByParticipant.remove(participantId);
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * Returns the lower-cased domain of a well-formed email, or null. Well-formed here means:
     * exactly one '@', no whitespace, a non-empty local part without leading, trailing or doubled
     * dots, and a domain with at least one dot and no empty labels. Not full RFC 5322, on purpose.
     */
    private static String emailDomain(String email) {
        if (email == null || email.chars().anyMatch(Character::isWhitespace)) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0 || at != email.lastIndexOf('@') || at == email.length() - 1) {
            return null;
        }
        String local = email.substring(0, at);
        String domain = email.substring(at + 1).toLowerCase(Locale.ROOT);
        if (hasEmptyDotSegment(local) || hasEmptyDotSegment(domain) || !domain.contains(".")) {
            return null;
        }
        return domain;
    }

    private static boolean hasEmptyDotSegment(String value) {
        return value.startsWith(".") || value.endsWith(".") || value.contains("..");
    }

    private enum SkillLevel {
        BEGINNER, INTERMEDIATE, ADVANCED;

        /** Exact, case-sensitive match; anything else is unsupported (null). */
        static SkillLevel parse(String value) {
            if (value == null) {
                return null;
            }
            for (SkillLevel level : values()) {
                if (level.name().equals(value)) {
                    return level;
                }
            }
            return null;
        }
    }

    /** Parsed once in addEvent, so registration never re-parses or meets a malformed string. */
    private record Requirements(boolean businessEmail, SkillLevel skillLevel) {

        static final Requirements NONE = new Requirements(false, null);

        /**
         * "" means no requirements. Otherwise comma-separated tokens, each trimmed, each either
         * "business_email" or "skill_level:LEVEL". Returns null for null, an empty token, an
         * unknown token, an unsupported level, or two different skill levels (no one could meet
         * them). Repeating the same requirement is harmless and accepted.
         */
        static Requirements parse(String raw) {
            if (raw == null) {
                return null;
            }
            if (raw.isEmpty()) {
                return NONE;
            }
            boolean businessEmail = false;
            SkillLevel skillLevel = null;
            for (String token : raw.split(",", -1)) {
                String requirement = token.trim();
                if (requirement.equals(BUSINESS_EMAIL)) {
                    businessEmail = true;
                } else if (requirement.startsWith(SKILL_LEVEL_PREFIX)) {
                    SkillLevel level = SkillLevel.parse(requirement.substring(SKILL_LEVEL_PREFIX.length()));
                    if (level == null || (skillLevel != null && skillLevel != level)) {
                        return null;
                    }
                    skillLevel = level;
                } else {
                    return null;
                }
            }
            return new Requirements(businessEmail, skillLevel);
        }

        boolean allows(String emailDomain, SkillLevel level) {
            if (businessEmail && PERSONAL_EMAIL_DOMAINS.contains(emailDomain)) {
                return false;
            }
            return skillLevel == null || skillLevel == level;
        }
    }

    /** What a waitlisted participant needs to be promoted later without new input. */
    private record Participant(String id, String email, SkillLevel skillLevel) {
    }

    private static final class Event {
        final String id;
        final String type;
        final int capacity;
        final Requirements requirements;
        final Map<String, Participant> confirmed = new HashMap<>();
        /** Insertion order is arrival order; the first entry is position 1. */
        final LinkedHashMap<String, Participant> waitlist = new LinkedHashMap<>();

        Event(String id, String type, int capacity, Requirements requirements) {
            this.id = id;
            this.type = type;
            this.capacity = capacity;
            this.requirements = requirements;
        }

        boolean contains(String participantId) {
            return confirmed.containsKey(participantId) || waitlist.containsKey(participantId);
        }
    }
}
