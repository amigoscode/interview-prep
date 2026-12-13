package com.amigoscode.equality.demo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Small printing helpers shared by Demo and Inspect. */
final class Tool {

    private Tool() {
    }

    /** One line of evidence: what was called, and what it returned. */
    static void line(String call, Object result) {
        line(call, result, "");
    }

    static void line(String call, Object result, String note) {
        String value = String.valueOf(result);
        String text = String.format("  %-36s %-" + Math.max(12, value.length()) + "s  %s", call, value, note);
        System.out.println(text.stripTrailing());
    }

    /** Runs the call. An exception is returned as its text instead of stopping the demo. */
    static Object attempt(Supplier<?> call) {
        try {
            return call.get();
        } catch (RuntimeException e) {
            return describe(e);
        }
    }

    /** "LazyInitializationException: Cannot lazily initialize ..." */
    static String describe(Throwable e) {
        String message = e.getMessage() == null ? "" : e.getMessage().lines().findFirst().orElse("");
        return e.getClass().getSimpleName() + (message.isEmpty() ? "" : ": " + message);
    }

    /** ClassName@1b2c3d: which Java object this is. */
    static String identity(Object object) {
        return object.getClass().getSimpleName() + "@" + Integer.toHexString(System.identityHashCode(object));
    }

    /** Prints rows as a plain text table. The first row is the header. */
    static void table(List<String[]> rows) {
        if (rows.size() == 1) {
            System.out.println("  (none)");
            return;
        }
        int[] widths = new int[rows.get(0).length];
        for (String[] row : rows) {
            for (int c = 0; c < row.length; c++) {
                widths[c] = Math.max(widths[c], row[c].length());
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder("  ");
            for (int c = 0; c < widths.length; c++) {
                line.append(String.format("%-" + widths[c] + "s", rows.get(r)[c])).append("  ");
            }
            System.out.println(line.toString().stripTrailing());
            if (r == 0) {
                StringBuilder rule = new StringBuilder("  ");
                for (int width : widths) {
                    rule.append("-".repeat(width)).append("  ");
                }
                System.out.println(rule.toString().stripTrailing());
            }
        }
    }

    static List<String[]> rows(String... header) {
        List<String[]> rows = new ArrayList<>();
        rows.add(header);
        return rows;
    }

    static void sql(List<String> statements) {
        if (statements.isEmpty()) {
            System.out.println("  (none)");
        }
        for (String statement : statements) {
            System.out.println("  " + statement);
        }
    }
}
