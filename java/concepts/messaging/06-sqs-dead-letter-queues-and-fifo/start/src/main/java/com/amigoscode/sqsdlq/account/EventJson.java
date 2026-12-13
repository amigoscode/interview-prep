package com.amigoscode.sqsdlq.account;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Turns account events into message bodies and back. */
public final class EventJson {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern EVENT_ID = Pattern.compile("\"eventId\"\\s*:\\s*\"([^\"]+)\"");

    private EventJson() {
    }

    public static String write(AccountEvent event) {
        return JSON.writeValueAsString(event);
    }

    /** Reads a message body. Throws {@link MalformedEventException} if it is not a complete, valid event. */
    public static AccountEvent parse(String body) {
        AccountEvent event;
        try {
            event = JSON.readValue(body, AccountEvent.class);
        } catch (JacksonException e) {
            throw new MalformedEventException("not valid JSON: " + e.getOriginalMessage());
        }
        if (event.eventId() == null || event.accountId() == null || event.type() == null || event.amount() <= 0) {
            throw new MalformedEventException("eventId, accountId, type and a positive amount are required");
        }
        return event;
    }

    /** The event id, read with a pattern so that it works on a broken body too. "?" if there is none. */
    public static String label(String body) {
        Matcher matcher = EVENT_ID.matcher(body == null ? "" : body);
        return matcher.find() ? matcher.group(1) : "?";
    }
}
