package com.amigoscode.resilience.support;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The value of one field in a small flat JSON answer, or null. */
public final class Json {

    private Json() {
    }

    public static String field(String body, String field) {
        Matcher matcher = Pattern.compile("\"" + field + "\"\\s*:\\s*(\"([^\"]*)\"|[-0-9.]+)").matcher(body == null ? "" : body);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(2) != null ? matcher.group(2) : matcher.group(1);
    }
}
