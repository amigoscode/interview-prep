package com.amigoscode.realdb.check;

import com.amigoscode.realdb.RealDatabaseApplication;
import com.amigoscode.realdb.catalogue.Book;
import com.amigoscode.realdb.catalogue.CatalogueService;
import com.amigoscode.realdb.catalogue.Format;
import com.amigoscode.realdb.check.probe.StudentSuite;
import com.amigoscode.realdb.check.probe.StudentSuite.Run;
import com.amigoscode.realdb.subscription.SubscriptionService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Runs your test suite, then the same four features in "production": the code in src/main, on the
 * Postgres from compose.yaml, with the schema built by the Flyway migrations. Run it with ./demo
 * (or .\demo on Windows).
 */
public final class Demo {

    /** One feature, tried in production. */
    private record Scenario(String name, boolean ok, List<String> lines) {
    }

    public static void main(String[] args) throws Exception {
        show(args);
        // The Spring contexts of your tests are still cached, with their threads: end the JVM here.
        StudentSuite.shutDown();
        System.exit(0);
    }

    private static void show(String[] args) throws Exception {
        if (args.length > 0) {
            System.out.println("Usage: ./demo        (Windows: .\\demo)");
            System.out.println();
            System.out.println("Runs your test suite, then the same features on real Postgres (docker compose up -d first).");
            return;
        }
        if (!Db.isUp()) {
            return;
        }

        System.out.println();
        System.out.println("1. YOUR TEST SUITE (src/test/java, everything outside check/)");
        System.out.println();
        Run run = StudentSuite.run(StudentSuite.Variant.AS_IS);
        Report.tests(run, "[GREEN]", "[RED]  ");
        System.out.println();
        System.out.println("  " + run.tests().size() + " tests: " + run.passedCount() + " green, "
                + run.failed().size() + " red, in " + run.millis() + " ms. The database each test class used:");
        System.out.println();
        Report.databases(run);

        Db.empty();
        SpringApplication app = new SpringApplication(RealDatabaseApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        List<Scenario> scenarios = new ArrayList<>();
        String migrations;
        String version;
        try (ConfigurableApplicationContext context = app.run("--spring.main.web-application-type=none")) {
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            CatalogueService catalogue = context.getBean(CatalogueService.class);
            SubscriptionService subscriptions = context.getBean(SubscriptionService.class);
            version = jdbc.queryForObject("show server_version", String.class).split(" ")[0];
            migrations = jdbc.queryForList("select 'V' || version || ' ' || description from flyway_schema_history"
                    + " where success order by installed_rank", String.class).stream().collect(Collectors.joining(", "));
            scenarios.add(topRated(catalogue));
            scenarios.add(audiobook(catalogue));
            scenarios.add(subscribeTwice(subscriptions, jdbc));
            scenarios.add(shelf(catalogue));
        }

        System.out.println();
        System.out.println("2. PRODUCTION: the same features, the code in src/main, on PostgreSQL " + version);
        System.out.println("   (compose.yaml, " + Db.URL + "), schema from Flyway: " + migrations);
        System.out.println();
        for (Scenario scenario : scenarios) {
            System.out.println("  " + (scenario.ok() ? "[OK]    " : "[BROKEN]") + " " + scenario.name());
            for (String line : scenario.lines()) {
                System.out.println("           " + line);
            }
        }

        long broken = scenarios.stream().filter(scenario -> !scenario.ok()).count();
        System.out.println();
        if (run.allPassed() && broken > 0) {
            System.out.println("RESULT: YOUR TESTS SAY GREEN, PRODUCTION SAYS BROKEN. " + run.passedCount() + " of "
                    + run.tests().size() + " tests pass, and " + broken + " of " + scenarios.size()
                    + " features are broken on Postgres.");
        } else if (broken > 0) {
            System.out.println("RESULT: BROKEN, AND YOUR TESTS SEE IT. " + run.failed().size() + " of " + run.tests().size()
                    + " tests fail, and " + broken + " of " + scenarios.size() + " features are broken on Postgres.");
        } else if (!run.allPassed()) {
            System.out.println("RESULT: PRODUCTION WORKS, BUT " + run.failed().size() + " OF " + run.tests().size()
                    + " TESTS FAIL. A red test on working code is a test to fix.");
        } else {
            System.out.println("RESULT: OK. All " + run.tests().size() + " tests pass, and all " + scenarios.size()
                    + " features work on Postgres.");
        }
        System.out.println();
    }

    private static Scenario topRated(CatalogueService catalogue) {
        try {
            rated(catalogue, "Dune", "4.8");
            rated(catalogue, "Emma", "3.9");
            catalogue.addBook("No Reviews Yet", Format.PAPERBACK, "fiction");
            rated(catalogue, "Hamlet", "4.2");
            List<Book> top = catalogue.topRated();
            boolean ok = true;
            boolean unratedSeen = false;
            for (Book book : top) {
                unratedSeen |= book.getRating() == null;
                ok &= book.getRating() == null || !unratedSeen;
            }
            List<String> lines = new ArrayList<>();
            lines.add("added:  Dune 4.8, Emma 3.9, No Reviews Yet (no rating), Hamlet 4.2");
            lines.add("top 3:  " + describe(top));
            if (!ok) {
                lines.add("A book nobody has reviewed is ahead of the best rated ones.");
            }
            return new Scenario("Top rated", ok, lines);
        } catch (RuntimeException e) {
            return new Scenario("Top rated", false, List.of(error(e)));
        }
    }

    private static Scenario audiobook(CatalogueService catalogue) {
        try {
            Book book = catalogue.addBook("Dune", Format.AUDIOBOOK, "audio");
            return new Scenario("Add an audiobook", true, List.of("saved: " + book.getTitle() + " (" + book.getFormat() + "), id " + book.getId()));
        } catch (RuntimeException e) {
            return new Scenario("Add an audiobook", false, List.of(error(e)));
        }
    }

    private static Scenario subscribeTwice(SubscriptionService subscriptions, JdbcTemplate jdbc) {
        String name = "Subscribe ann@example.com, then Ann@Example.COM";
        try {
            SubscriptionService.Outcome first = subscriptions.subscribe("ann@example.com");
            SubscriptionService.Outcome second = subscriptions.subscribe("Ann@Example.COM");
            int rows = jdbc.queryForObject("select count(*) from subscriber", Integer.class);
            boolean ok = first == SubscriptionService.Outcome.SUBSCRIBED
                    && second == SubscriptionService.Outcome.ALREADY_SUBSCRIBED && rows == 1;
            return new Scenario(name, ok, List.of(first + ", then " + second + ". Rows in subscriber: " + rows));
        } catch (RuntimeException e) {
            return new Scenario(name, false, List.of(error(e)));
        }
    }

    private static Scenario shelf(CatalogueService catalogue) {
        String name = "Shelf \"classics\" after a review of Beloved";
        try {
            Book beloved = catalogue.addBook("Beloved", Format.PAPERBACK, "classics");
            catalogue.addBook("Middlemarch", Format.HARDCOVER, "classics");
            catalogue.addBook("Rebecca", Format.EBOOK, "classics");
            catalogue.rate(beloved.getId(), new BigDecimal("4.5"));
            List<Book> shelf = catalogue.shelf("classics");
            List<String> titles = shelf.stream().map(Book::getTitle).toList();
            boolean ok = titles.equals(List.of("Beloved", "Middlemarch", "Rebecca"));
            List<String> lines = new ArrayList<>();
            lines.add("added:  Beloved, Middlemarch, Rebecca. Then Beloved got a rating.");
            lines.add("listed: " + String.join(", ", titles));
            if (!ok) {
                lines.add("Not the order they were added in.");
            }
            return new Scenario(name, ok, lines);
        } catch (RuntimeException e) {
            return new Scenario(name, false, List.of(error(e)));
        }
    }

    private static void rated(CatalogueService catalogue, String title, String rating) {
        Book book = catalogue.addBook(title, Format.PAPERBACK, "fiction");
        catalogue.rate(book.getId(), new BigDecimal(rating));
    }

    private static String describe(List<Book> books) {
        return books.stream()
                .map(book -> book.getTitle() + (book.getRating() == null ? " (no rating)" : " " + book.getRating()))
                .collect(Collectors.joining(", "));
    }

    /** The database's own words: the first line of the deepest cause. */
    private static String error(Throwable throwable) {
        Throwable deepest = throwable;
        while (deepest.getCause() != null && deepest.getCause() != deepest) {
            deepest = deepest.getCause();
        }
        String message = deepest.getMessage() == null ? deepest.getClass().getSimpleName() : deepest.getMessage();
        return Report.shorten(message.lines().findFirst().orElse(message), 150);
    }

    private Demo() {
    }
}
