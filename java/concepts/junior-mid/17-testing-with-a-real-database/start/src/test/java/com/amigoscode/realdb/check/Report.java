package com.amigoscode.realdb.check;

import com.amigoscode.realdb.check.probe.Recording;
import com.amigoscode.realdb.check.probe.StudentSuite.Run;
import com.amigoscode.realdb.check.probe.StudentSuite.TestResult;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.test.context.BootstrapWith;

/** Printing shared by ./demo and ./inspect. Plain ASCII, so it looks the same in every terminal. */
final class Report {

    private Report() {
    }

    static void tests(Run run, String green, String red) {
        for (TestResult test : run.tests()) {
            System.out.println("  " + (test.passed() ? green : red) + " " + test.name());
            if (!test.passed()) {
                System.out.println("         " + shorten(test.failure(), 150));
            }
        }
    }

    /** One row per test class: the database it talked to, or that it started no Spring at all. */
    static void databases(Run run) {
        Map<Class<?>, Recording.ContextInfo> spring = Recording.classes();
        Set<String> classes = new LinkedHashSet<>();
        run.tests().forEach(test -> classes.add(test.className()));
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"test class", "database", "url"});
        for (String className : classes) {
            String simple = className.substring(className.lastIndexOf('.') + 1);
            Recording.ContextInfo context = spring.entrySet().stream()
                    .filter(entry -> entry.getKey().getName().equals(className))
                    .map(Map.Entry::getValue)
                    .findFirst().orElse(null);
            if (context == null && isSpringTest(className)) {
                rows.add(new String[] {simple, "none", "its Spring context did not start (see the failure above)"});
            } else if (context == null) {
                rows.add(new String[] {simple, "none", "no Spring context: a plain unit test"});
            } else {
                rows.add(new String[] {simple, product(context.database), context.database.url()});
            }
        }
        table(rows);
    }

    private static boolean isSpringTest(String className) {
        try {
            Class<?> type = Class.forName(className);
            return MergedAnnotations.from(type, MergedAnnotations.SearchStrategy.TYPE_HIERARCHY).isPresent(BootstrapWith.class);
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    static String product(Recording.DatabaseInfo database) {
        if (database.product().equals("none")) {
            return "no DataSource";
        }
        String version = database.version().split(" ")[0];
        return database.product() + " " + version;
    }

    static void table(List<String[]> rows) {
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

    static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        String ascii = text.replaceAll("[^\\x20-\\x7E]", "?");
        return ascii.length() <= max ? ascii : ascii.substring(0, max) + "...";
    }
}
