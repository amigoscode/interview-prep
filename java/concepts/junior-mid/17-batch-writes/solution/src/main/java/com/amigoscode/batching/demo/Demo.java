package com.amigoscode.batching.demo;

import com.amigoscode.batching.BatchingApplication;
import com.amigoscode.batching.db.ManagedEntities;
import com.amigoscode.batching.db.Recording;
import com.amigoscode.batching.db.SqlCall;
import com.amigoscode.batching.db.SqlRecorder;
import com.amigoscode.batching.price.PriceChange;
import com.amigoscode.batching.product.Product;
import com.amigoscode.batching.product.StockLevel;
import jakarta.persistence.EntityManagerFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.generator.Generator;
import org.hibernate.id.IdentityGenerator;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.postgresql.core.BaseConnection;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * Starts the real application, sends it a generated CSV feed over HTTP, and prints how many round
 * trips the import made to Postgres, what Postgres executed, and how many entities Hibernate held in
 * memory. Run it with ./demo (or .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private static final List<String> STRATEGIES = List.of("one-by-one", "batched", "rewrite", "jdbc", "copy");
    private static final int WIDTH = 74;

    private record Options(String strategy, int rows, boolean stock, boolean prices, Boolean rewrite, boolean sql) {

        /** The strategy the application knows: "rewrite" is "batched" with the driver setting on. */
        String appStrategy() {
            return strategy.equals("rewrite") ? "batched" : strategy;
        }

        boolean jpa() {
            return prices || !(strategy.equals("jdbc") || strategy.equals("copy"));
        }
    }

    /** One HTTP request and everything it caused. */
    private record Phase(String title, int status, String body, Recording recording,
                         List<ServerStats.Executed> executed, int peakEntities, long millis) {

        int rowsWritten() {
            return recording.calls().stream()
                    .filter(call -> call.startsWith("insert") || call.startsWith("update") || call.startsWith("copy"))
                    .mapToInt(SqlCall::rows)
                    .sum();
        }
    }

    public static void main(String[] args) throws Exception {
        Options options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
            System.out.println();
            printHelp();
            return;
        }
        if (options == null) {
            printHelp();
            return;
        }
        if (!Db.isUp()) {
            return;
        }

        List<String> springArgs = new ArrayList<>(List.of(
                "--server.port=0",
                "--logging.level.root=WARN",
                "--logging.level.org.apache.catalina.core.ContainerBase=OFF",
                "--spring.web.error.include-message=always"));
        Boolean rewrite = options.strategy().equals("rewrite") ? Boolean.TRUE : options.rewrite();

        SpringApplication app = new SpringApplication(BatchingApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        if (rewrite != null) {
            // An option on the URL beats a driver property, so the override goes on the URL itself.
            app.addInitializers(context -> {
                var environment = context.getEnvironment();
                String url = withRewrite(environment.getProperty("spring.datasource.url", Db.URL), rewrite);
                environment.getPropertySources().addFirst(new MapPropertySource("demo-rewrite",
                        java.util.Map.of("spring.datasource.url", url)));
            });
        }
        try (ConfigurableApplicationContext context = app.run(springArgs.toArray(String[]::new))) {
            run(options, context);
        }
    }

    private static void run(Options options, ConfigurableApplicationContext context) throws Exception {
        String baseUrl = "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        int batchSize = context.getEnvironment().getProperty("spring.jpa.properties.hibernate.jdbc.batch_size", Integer.class, 0);

        // A throwaway request first, so the import is not slowed down by start-up work.
        http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/warm-up")).build(), HttpResponse.BodyHandlers.discarding());

        printHeader(options, context, batchSize);

        List<Phase> phases = new ArrayList<>();
        try (Connection server = Db.connect()) {
            boolean serverStats = ServerStats.available(server);
            if (options.prices()) {
                phases.add(send(http, server, serverStats, "PRICE HISTORY: " + number(options.rows()) + " price changes, saveAll()",
                        "POST", baseUrl + "/api/imports/prices", Feed.products(options.rows(), false)));
            } else {
                phases.add(send(http, server, serverStats, "IMPORT: " + number(options.rows()) + " new products"
                                + (options.stock() ? ", each with 3 stock levels" : ""),
                        "POST", baseUrl + "/api/imports/products?strategy=" + options.appStrategy(),
                        Feed.products(options.rows(), options.stock())));
                if (options.stock() && phases.getFirst().status() == 200) {
                    phases.add(send(http, server, serverStats, "UPDATE: the next day's feed, a new price and new stock for every product",
                            "PUT", baseUrl + "/api/imports/products", Feed.nextDay(options.rows())));
                }
            }
            if (!serverStats) {
                System.out.println("(pg_stat_statements is not loaded in this Postgres, so the server side is not shown.");
                System.out.println(" The compose.yaml of this project loads it: docker compose down, then docker compose up -d.)");
                System.out.println();
            }
        }

        for (Phase phase : phases) {
            print(phase, options.sql());
        }

        long products;
        long stockLevels;
        long priceChanges;
        try (Connection connection = Db.connect()) {
            products = count(connection, "product");
            stockLevels = count(connection, "stock_level");
            priceChanges = count(connection, "price_change");
        }
        System.out.println("Rows in the database:  " + number(products) + " products, " + number(stockLevels)
                + " stock levels, " + number(priceChanges) + " price changes");
        System.out.println();

        printResults(options, phases, batchSize, options.prices() ? priceChanges : products);
    }

    private static long count(Connection connection, String table) throws java.sql.SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery("select count(*) from " + table)) {
            result.next();
            return result.getLong(1);
        }
    }

    private static Phase send(HttpClient http, Connection server, boolean serverStats, String title,
                              String method, String url, String csv) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "text/csv")
                .method(method, HttpRequest.BodyPublishers.ofString(csv))
                .build();
        if (serverStats) {
            ServerStats.reset(server);
        }
        ManagedEntities.reset();
        SqlRecorder.start();
        long started = System.nanoTime();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        long millis = (System.nanoTime() - started) / 1_000_000;
        Recording recording = SqlRecorder.stop();
        List<ServerStats.Executed> executed = serverStats ? ServerStats.read(server) : List.of();
        return new Phase(title, response.statusCode(), response.body(), recording, executed, ManagedEntities.peak(), millis);
    }

    /** The URL with reWriteBatchedInserts set to the given value, whatever it said before. */
    private static String withRewrite(String url, boolean on) {
        String clean = url.replaceAll("(?i)([?&])reWriteBatchedInserts=[^&]*&?", "$1").replaceAll("[?&]$", "");
        return clean + (clean.contains("?") ? "&" : "?") + "reWriteBatchedInserts=" + on;
    }

    private static void printHeader(Options options, ConfigurableApplicationContext context, int batchSize) {
        // Ask the driver itself: the option can come from the URL or from a driver property.
        String rewrite = "?";
        try (Connection connection = context.getBean(DataSource.class).getConnection()) {
            rewrite = String.valueOf(connection.unwrap(BaseConnection.class).getQueryExecutor().isReWriteBatchedInsertsEnabled());
        } catch (Exception ignored) {
            // Not the Postgres driver: leave it as "?".
        }
        var environment = context.getEnvironment();
        System.out.println();
        System.out.println("Strategy: " + options.strategy() + (options.prices() ? " (ignored: --prices always uses saveAll)" : "")
                + " | rows: " + number(options.rows()));
        System.out.println("Settings: hibernate.jdbc.batch_size=" + (batchSize == 0 ? "(not set)" : batchSize)
                + " | order_inserts=" + environment.getProperty("spring.jpa.properties.hibernate.order_inserts", "false")
                + " | order_updates=" + environment.getProperty("spring.jpa.properties.hibernate.order_updates", "false")
                + " | reWriteBatchedInserts=" + rewrite);
        SessionFactoryImplementor hibernate = context.getBean(EntityManagerFactory.class).unwrap(SessionFactoryImplementor.class);
        if (options.prices()) {
            System.out.println("PriceChange ids: " + describe(generator(hibernate, PriceChange.class)));
        } else if (options.jpa()) {
            System.out.println("Product ids:     " + describe(generator(hibernate, Product.class)));
            if (options.stock()) {
                System.out.println("StockLevel ids:  " + describe(generator(hibernate, StockLevel.class)));
            }
        } else {
            System.out.println("Product ids:     the column default, nextval('product_seq') or the identity. No entities.");
        }
        System.out.println();
    }

    private static Generator generator(SessionFactoryImplementor hibernate, Class<?> entity) {
        return hibernate.getMappingMetamodel().getEntityDescriptor(entity).getGenerator();
    }

    private static String describe(Generator generator) {
        if (generator == null) {
            return "assigned in Java: Hibernate generates nothing";
        }
        if (generator instanceof IdentityGenerator) {
            return "IDENTITY. Postgres makes each id while it runs the INSERT";
        }
        if (generator instanceof SequenceStyleGenerator sequence) {
            int allocation = sequence.getOptimizer().getIncrementSize();
            return "SEQUENCE " + sequence.getDatabaseStructure().getPhysicalName().getObjectName().getText()
                    + ", allocationSize " + allocation + " (" + sequence.getOptimizer().getClass().getSimpleName()
                    + ": " + (allocation == 1 ? "one nextval per row" : "one nextval per " + allocation + " ids") + ")";
        }
        String name = generator.getClass().getSimpleName();
        if (name.equals("UuidGenerator")) {
            return "UuidGenerator. Hibernate makes a UUID in memory when the entity is persisted";
        }
        return name.equals("Assigned") ? "assigned in Java: Hibernate generates nothing" : name;
    }

    private static void print(Phase phase, boolean sql) {
        System.out.println(phase.title());
        System.out.println("=".repeat(Math.min(phase.title().length(), WIDTH + 20)));
        if (phase.status() != 200) {
            System.out.println();
            System.out.println("  HTTP " + phase.status() + ": " + phase.body());
            System.out.println();
            return;
        }
        Recording recording = phase.recording();
        System.out.println();
        System.out.println("What the application sent, counted at the JDBC driver (one execute or executeBatch = one round trip)");
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"round trips", "rows", "batches (count x size)", "statement"});
        for (Recording.Shape shape : recording.shapes()) {
            rows.add(new String[] {number(shape.roundTrips()), number(shape.rows()), shape.describeBatches(), clip(shape.sql())});
        }
        Table.print(rows, 0, 1);
        if (sql) {
            System.out.println();
            System.out.println("The first 25 round trips, in the order they were sent");
            List<SqlCall> calls = recording.calls();
            for (int i = 0; i < Math.min(25, calls.size()); i++) {
                SqlCall call = calls.get(i);
                System.out.printf("  %4d  %-6s %4d row%s  %s%n", i + 1, call.kind().name().toLowerCase(Locale.ROOT),
                        call.rows(), call.rows() == 1 ? " " : "s", clip(call.shape()));
            }
        }
        if (!phase.executed().isEmpty()) {
            System.out.println();
            System.out.println("What Postgres executed, counted by the server (pg_stat_statements)");
            List<String[]> executed = new ArrayList<>();
            executed.add(new String[] {"executions", "rows", "rows each", "statement"});
            for (ServerStats.Executed statement : phase.executed()) {
                long each = statement.calls() == 0 ? 0 : statement.rows() / statement.calls();
                executed.add(new String[] {number(statement.calls()), number(statement.rows()), number(each),
                        clip(ServerStats.shorten(statement.query()))});
            }
            Table.print(executed, 0, 1, 2);
        }
        System.out.println();
        System.out.println("Round trips:           " + number(recording.roundTrips()));
        System.out.println("Commits:               " + number(recording.commits()));
        System.out.println("Peak entities held:    " + number(phase.peakEntities())
                + "   (the most entities in Hibernate's persistence context at one flush)");
        System.out.println("Time taken:            " + number(phase.millis()) + " ms");
        System.out.println();
    }

    private static void printResults(Options options, List<Phase> phases, int batchSize, long rowsStored) {
        List<String> problems = new ArrayList<>();
        for (Phase phase : phases) {
            if (phase.status() != 200) {
                problems.add("FAILED. " + phase.title().split(":")[0] + " returned HTTP " + phase.status() + ".");
                continue;
            }
            Recording recording = phase.recording();
            String what = phase.title().split(":")[0].toLowerCase(Locale.ROOT);
            int selects = recording.roundTrips("select") - recording.roundTrips("select nextval");
            if (options.prices() && selects > 0) {
                problems.add(number(selects) + " SELECTS. saveAll() looked up every price change before inserting it.");
            }
            if (recording.commits() > 1) {
                problems.add(number(recording.commits()) + " COMMITS. Every row was its own transaction.");
            }
            int rowsWritten = phase.rowsWritten();
            if (recording.roundTrips() * 10L > rowsWritten) {
                problems.add(number(recording.roundTrips()) + " ROUND TRIPS. The " + what + " wrote " + number(rowsWritten)
                        + " rows, " + perTrip(rowsWritten, recording.roundTrips()) + " per round trip.");
            }
            boolean importPhase = phase == phases.getFirst() && !options.prices() && options.jpa();
            if (importPhase && batchSize > 0 && phase.peakEntities() > 4 * batchSize) {
                problems.add(number(phase.peakEntities()) + " ENTITIES IN MEMORY. The persistence context held the whole "
                        + what + " until it ended.");
            }
        }
        if (problems.isEmpty()) {
            Phase first = phases.getFirst();
            StringBuilder ok = new StringBuilder("RESULT: OK. " + number(rowsStored) + " rows in "
                    + roundTrips(first.recording().roundTrips()));
            if (phases.size() > 1) {
                ok.append(", updated in ").append(roundTrips(phases.get(1).recording().roundTrips()));
            }
            if (!options.prices() && options.jpa()) {
                ok.append(", at most ").append(number(first.peakEntities())).append(" entities in memory");
            }
            System.out.println(ok.append('.'));
        } else {
            problems.forEach(problem -> System.out.println("RESULT: " + problem));
        }
        System.out.println();
    }

    private static String roundTrips(int count) {
        return number(count) + (count == 1 ? " round trip" : " round trips");
    }

    private static String perTrip(int rows, int roundTrips) {
        double average = roundTrips == 0 ? 0 : (double) rows / roundTrips;
        return String.format(Locale.US, "%.1f", average);
    }

    private static String clip(String sql) {
        return sql.length() > WIDTH ? sql.substring(0, WIDTH - 3) + "..." : sql;
    }

    static String number(long value) {
        return String.format(Locale.US, "%,d", value);
    }

    private static Options parse(String[] args) {
        String strategy = "batched";
        int rows = 10_000;
        boolean stock = false;
        boolean prices = false;
        Boolean rewrite = null;
        boolean sql = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--strategy" -> {
                    strategy = value(args, ++i, arg).toLowerCase(Locale.ROOT);
                    if (!STRATEGIES.contains(strategy)) {
                        throw new IllegalArgumentException("Unknown strategy '" + strategy + "'. Use one of: " + String.join(", ", STRATEGIES));
                    }
                }
                case "--rows" -> rows = number(value(args, ++i, arg), arg, 1, 100_000);
                case "--stock" -> stock = true;
                case "--prices" -> prices = true;
                case "--rewrite" -> {
                    String value = value(args, ++i, arg).toLowerCase(Locale.ROOT);
                    if (!value.equals("on") && !value.equals("off")) {
                        throw new IllegalArgumentException("--rewrite must be on or off, got: " + value);
                    }
                    rewrite = value.equals("on");
                }
                case "--sql" -> sql = true;
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        if (stock && prices) {
            throw new IllegalArgumentException("Use --stock or --prices, not both.");
        }
        if (stock && (strategy.equals("jdbc") || strategy.equals("copy"))) {
            throw new IllegalArgumentException("--stock needs JPA: the " + strategy + " importer does not write stock levels (that is one of its trade-offs).");
        }
        return new Options(strategy, rows, stock, prices, rewrite, sql);
    }

    private static String value(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[index];
    }

    private static int number(String value, String option, int min, int max) {
        try {
            int number = Integer.parseInt(value.replace(",", "").replace("_", ""));
            if (number < min || number > max) {
                throw new NumberFormatException();
            }
            return number;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(option + " must be a number from " + min + " to " + number(max) + ", got: " + value);
        }
    }

    private static void printHelp() {
        System.out.println("Usage: ./demo [options]        (Windows: .\\demo [options])");
        System.out.println();
        System.out.println("  --rows <n>            how many products the feed has (default: 10000)");
        System.out.println("  --strategy <name>     how they reach the database (default: batched)");
        System.out.println("                          one-by-one  JPA, one transaction per row (never changes: the reference)");
        System.out.println("                          batched     JPA, one transaction, saveAll (Tasks 2 to 6 change this)");
        System.out.println("                          rewrite     batched, with reWriteBatchedInserts=true for this run");
        System.out.println("                          jdbc        JdbcTemplate.batchUpdate, no entities (Task 8)");
        System.out.println("                          copy        Postgres COPY through the driver's CopyManager (Task 8)");
        System.out.println("  --rewrite on|off      force reWriteBatchedInserts for this run (default: application.properties)");
        System.out.println("  --stock               every product gets 3 stock levels, then a second feed updates them all");
        System.out.println("  --prices              write the price history instead: ids are UUIDs made in Java");
        System.out.println("  --sql                 also list the first 25 round trips, in order");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --strategy rewrite");
        System.out.println("  ./demo --stock --rows 2000");
        System.out.println("  ./demo --prices --rows 1000");
        System.out.println("  ./demo --strategy copy --rows 100000");
    }

    private Demo() {
    }
}
