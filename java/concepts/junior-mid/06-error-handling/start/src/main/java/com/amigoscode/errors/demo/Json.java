package com.amigoscode.errors.demo;

import java.util.List;

/** Just enough JSON for the tools: indent a body for printing, and spot internals in it. */
final class Json {

    /** Text that has no business in a response: class names, stack frames, SQL. */
    private static final List<String> INTERNALS = List.of(
            "exception", "java.", "com.amigoscode", "org.springframework", "org.hibernate", "\"trace\"",
            "insert into", "duplicate key", "orders_reference_key");

    private Json() {
    }

    /** Re-indents a JSON document, two spaces per level. Text that is not JSON is returned as it is. */
    static String pretty(String json) {
        String text = json.strip();
        if (!text.startsWith("{") && !text.startsWith("[")) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        int depth = 0;
        boolean inString = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < text.length()) {
                    out.append(text.charAt(++i));
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> {
                    inString = true;
                    out.append(c);
                }
                case '{', '[' -> {
                    char closing = c == '{' ? '}' : ']';
                    if (i + 1 < text.length() && text.charAt(i + 1) == closing) {
                        out.append(c).append(closing);
                        i++;
                    } else {
                        out.append(c).append('\n').append("  ".repeat(++depth));
                    }
                }
                case '}', ']' -> out.append('\n').append("  ".repeat(--depth)).append(c);
                case ',' -> out.append(c).append('\n').append("  ".repeat(depth));
                case ':' -> out.append(": ");
                case ' ', '\n', '\r', '\t' -> {
                }
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** True when an error body shows the client something from inside the server. */
    static boolean leaksInternals(String body) {
        String text = body.toLowerCase();
        return INTERNALS.stream().anyMatch(text::contains);
    }

    /** The value of a string field, or null. Good enough for "errorId". */
    static String field(String json, String name) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return matcher.find() ? matcher.group(1) : null;
    }
}
