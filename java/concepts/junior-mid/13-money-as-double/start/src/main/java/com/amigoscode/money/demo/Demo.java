package com.amigoscode.money.demo;

import com.amigoscode.money.invoice.InvoiceMath;
import com.amigoscode.money.payment.ChargeKey;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Starts the real application, sends it real HTTP requests and prints what came back, next to what
 * the right answer is. Run it with ./demo (or .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private static final List<String> SCENARIOS = List.of("payments", "refund", "traps", "vat", "split", "json", "all");

    private record Options(String scenario, int count, BigDecimal amount, String currency, int people,
                           RoundingMode roundingMode) {
    }

    private final Options options;
    private final Http http;
    private final JdbcTemplate jdbc;
    private final List<String> results = new ArrayList<>();

    private Demo(Options options, Http http, JdbcTemplate jdbc) {
        this.options = options;
        this.http = http;
        this.jdbc = jdbc;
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

        List<String> appArgs = new ArrayList<>();
        if (options.roundingMode() != null) {
            appArgs.add("--billing.vat.rounding-mode=" + options.roundingMode());
        }
        ConfigurableApplicationContext context;
        try {
            context = App.start(appArgs);
        } catch (RuntimeException e) {
            System.out.println();
            System.out.println("The application did not start:");
            System.out.println("  " + App.why(e));
            System.out.println();
            System.out.println("RESULT: DID NOT START. Read the message above: it names the field and the column.");
            System.out.println();
            return;
        }
        try (context) {
            Demo demo = new Demo(options, new Http(App.baseUrl(context)), context.getBean(JdbcTemplate.class));
            demo.run();
        }
    }

    private void run() throws Exception {
        if (!options.scenario().equals("all")) {
            runScenario(options.scenario());
            return;
        }
        Map<String, List<String>> summary = new LinkedHashMap<>();
        for (String scenario : SCENARIOS.subList(0, SCENARIOS.size() - 1)) {
            results.clear();
            runScenario(scenario);
            summary.put(scenario, List.copyOf(results));
            System.out.println("------------------------------------------------------------------------");
        }
        System.out.println();
        System.out.println("SUMMARY");
        for (Map.Entry<String, List<String>> entry : summary.entrySet()) {
            for (String result : entry.getValue()) {
                System.out.printf("  %-9s %s%n", entry.getKey(), result);
            }
        }
        System.out.println();
    }

    private void runScenario(String scenario) throws Exception {
        jdbc.execute("truncate table payment restart identity");
        switch (scenario) {
            case "payments" -> payments();
            case "refund" -> refund();
            case "traps" -> traps();
            case "vat" -> vat();
            case "split" -> split();
            case "json" -> json();
            default -> throw new IllegalStateException(scenario);
        }
        System.out.println();
        results.forEach(System.out::println);
        System.out.println();
    }

    // ---------------------------------------------------------------------------------------------
    // payments: many small payments, one daily total

    private void payments() throws Exception {
        BigDecimal amount = options.amount() == null ? new BigDecimal("0.10") : options.amount();
        int count = options.count();
        System.out.println();
        System.out.println("Scenario: payments | " + count + " payments of " + amount.toPlainString() + " EUR, captured today");
        System.out.println();

        String body = "{\"amount\":\"" + amount.toPlainString() + "\"}";
        System.out.println("POST /api/payments  " + body + "   x " + count);
        Http.Response first = null;
        for (int i = 0; i < count; i++) {
            Http.Response response = http.post("/api/payments", body);
            if (first == null) {
                first = response;
            }
            if (response.status() != 201) {
                System.out.println("     " + response.status() + " " + Http.shorten(response.body(), 150));
                results.add(refusedOrError(response, "Payment " + (i + 1)));
                return;
            }
        }
        System.out.println("     first answer: " + first.status() + " " + Http.shorten(first.body(), 150));
        Http.Response daily = http.get("/api/payments/daily-total");
        System.out.println("GET  /api/payments/daily-total");
        System.out.println("     " + daily.status() + " " + Http.shorten(daily.body(), 150));
        if (daily.status() != 200) {
            results.add("RESULT: ERROR. The daily total was answered with " + daily.status() + ".");
            return;
        }

        BigDecimal expected = amount.multiply(BigDecimal.valueOf(count));
        BigDecimal appTotal = Http.amount(daily.get("total"));
        long payoutCents = daily.get("payoutCents").asLong();
        BigDecimal payout = BigDecimal.valueOf(payoutCents, 2);
        String postgresSum = jdbc.queryForObject("select sum(amount)::text from payment", String.class);
        String columnType = jdbc.queryForObject("""
                select data_type from information_schema.columns
                 where table_name = 'payment' and column_name = 'amount'
                """, String.class);

        System.out.println();
        System.out.println("What the payments add up to:       " + expected.toPlainString()
                + "   (" + count + " x " + amount.toPlainString() + ", worked out by the demo with BigDecimal)");
        System.out.println("Total from the app:                " + appTotal.toPlainString());
        System.out.println("Total from Postgres, sum(amount):  " + postgresSum + "   (column type: " + columnType + ")");
        System.out.println("Paid out to the shop's bank:       " + payout.toPlainString() + "   (payoutCents: " + payoutCents + ")");

        boolean payoutWrong = payout.compareTo(expected) != 0;
        if (payoutWrong) {
            results.add("RESULT: OFF BY " + expected.subtract(payout).abs().toPlainString() + ". " + count
                    + " payments of " + amount.toPlainString() + " add up to " + expected.toPlainString()
                    + ", but " + payout.toPlainString() + " is paid out.");
        }
        if (appTotal.compareTo(expected) != 0) {
            results.add("RESULT: DRIFT. The app's total says " + appTotal.toPlainString() + ", not "
                    + expected.toPlainString() + ".");
        }
        if (new BigDecimal(postgresSum).compareTo(expected) != 0) {
            results.add("RESULT: DRIFT IN POSTGRES. sum(amount) over a " + columnType + " column says "
                    + postgresSum + ", not " + expected.toPlainString() + ".");
        }
        if (results.isEmpty()) {
            results.add("RESULT: OK. " + count + " payments of " + amount.toPlainString() + " add up to "
                    + expected.toPlainString() + ": the app, Postgres and the payout (" + payoutCents
                    + " cents) all agree.");
        }
    }

    // ---------------------------------------------------------------------------------------------
    // refund: one payment, refunded in two parts

    private void refund() throws Exception {
        System.out.println();
        System.out.println("Scenario: refund | capture 19.99 EUR, refund 10.00 for one item, then the remaining 9.99");
        System.out.println();

        Http.Response captured = step("POST /api/payments", "/api/payments", "{\"amount\":\"19.99\"}");
        if (captured.status() != 201) {
            results.add("RESULT: ERROR. The payment was answered with " + captured.status() + ".");
            return;
        }
        long id = captured.get("id").asLong();
        String refunds = "/api/payments/" + id + "/refunds";
        Http.Response first = step("POST " + refunds, refunds, "{\"amount\":\"10.00\"}");
        Http.Response second = step("POST " + refunds, refunds, "{\"amount\":\"9.99\"}");

        Map<String, Object> row = jdbc.queryForMap(
                "select amount::text as amount, refunded::text as refunded, status from payment where id = ?", id);
        System.out.println();
        System.out.println("Captured:                 19.99");
        System.out.println("Refunded, worked by hand: 10.00 + 9.99 = 19.99");
        System.out.println("In the database:          amount " + row.get("amount") + ", refunded " + row.get("refunded")
                + ", status " + row.get("status"));

        if (first.status() != 200) {
            results.add("RESULT: ERROR. The first refund was answered with " + first.status() + ".");
        } else if (second.status() == 422) {
            results.add("RESULT: REFUND REFUSED. 10.00 + 9.99 is exactly 19.99, but the app said the refunds"
                    + " add up to more than the 19.99 captured.");
        } else if (second.status() != 200) {
            results.add("RESULT: ERROR. The second refund was answered with " + second.status() + ".");
        } else if (!"REFUNDED".equals(row.get("status"))) {
            results.add("RESULT: NOT FULLY REFUNDED. Everything was refunded, but the status is " + row.get("status") + ".");
        } else {
            results.add("RESULT: OK. 19.99 captured, 10.00 + 9.99 refunded, status REFUNDED.");
        }
    }

    /** A 400 is the API refusing bad input, which can be the right answer. Anything else is an error. */
    private static String refusedOrError(Http.Response response, String what) {
        if (response.status() == 400 && response.get("message") != null) {
            return "RESULT: REFUSED. " + what + " was answered with 400: " + response.get("message").asString();
        }
        return "RESULT: ERROR. " + what + " was answered with " + response.status() + ".";
    }

    private Http.Response step(String label, String path, String body) throws Exception {
        System.out.println(label + "  " + body);
        Http.Response response = http.post(path, body);
        System.out.println("     " + response.status() + " " + Http.shorten(response.body(), 170));
        return response;
    }

    // ---------------------------------------------------------------------------------------------
    // traps: what BigDecimal does that surprises people

    private void traps() throws Exception {
        System.out.println();
        System.out.println("Scenario: traps | the BigDecimal mistakes that compile, run, and give a wrong answer");
        List<String> hit = new ArrayList<>();

        System.out.println();
        System.out.println("1. Where the BigDecimal comes from");
        fact("new BigDecimal(0.1)", new BigDecimal(0.1).toPlainString());
        fact("BigDecimal.valueOf(0.1)", BigDecimal.valueOf(0.1).toPlainString());
        fact("new BigDecimal(\"0.1\")", new BigDecimal("0.1").toPlainString());
        fact("new BigDecimal(15 / 100.0)", new BigDecimal(15 / 100.0).toPlainString());
        BigDecimal discount = InvoiceMath.percentOf(new BigDecimal("9.90"), 15);
        verdict("InvoiceMath.percentOf(9.90, 15)", discount.toPlainString(),
                discount.compareTo(new BigDecimal("1.49")) == 0, "15% of 9.90 is 1.485: half up, that is 1.49");
        if (discount.compareTo(new BigDecimal("1.49")) != 0) {
            hit.add("percentOf");
        }
        Http.Response quote = http.post("/api/invoices/quote", """
                {"vatRate":"0.20","discountPercent":15,"lines":[{"description":"Notebook","unitPrice":"9.90","quantity":1}]}""");
        JsonNode line = quote.json() == null || quote.json().get("lines") == null ? null : quote.json().get("lines").get(0);
        fact("POST /api/invoices/quote, 9.90 at 15% off", line == null
                ? quote.status() + " " + Http.shorten(quote.body(), 90)
                : "net " + Http.amount(line.get("net")).toPlainString() + "   (9.90 - 1.49 = 8.41)");

        System.out.println();
        System.out.println("2. equals is not compareTo");
        fact("new BigDecimal(\"2.0\").equals(new BigDecimal(\"2.00\"))", String.valueOf(new BigDecimal("2.0").equals(new BigDecimal("2.00"))));
        fact("new BigDecimal(\"2.0\").compareTo(new BigDecimal(\"2.00\"))", String.valueOf(new BigDecimal("2.0").compareTo(new BigDecimal("2.00"))));
        fact("a HashSet of BigDecimal 2.0 and 2.00: size()", String.valueOf(new HashSet<>(List.of(new BigDecimal("2.0"), new BigDecimal("2.00"))).size()));
        boolean paid = InvoiceMath.isPaidInFull(new BigDecimal("100.00"), new BigDecimal("100"));
        verdict("InvoiceMath.isPaidInFull(due 100.00, paid 100)", String.valueOf(paid), paid, "100 euros paid of 100.00 due");
        if (!paid) {
            hit.add("isPaidInFull");
        }
        Set<ChargeKey> seen = new HashSet<>();
        seen.add(new ChargeKey("INV-7", new BigDecimal("10.0")));
        seen.add(new ChargeKey("INV-7", new BigDecimal("10.00")));
        verdict("a HashSet of ChargeKey(INV-7, 10.0) and (INV-7, 10.00)", seen.size() + (seen.size() == 1 ? " entry" : " entries"),
                seen.size() == 1, "the same charge twice: a double click");
        if (seen.size() != 1) {
            hit.add("ChargeKey");
        }

        System.out.println();
        System.out.println("3. divide");
        String unitPrice = attempt(() -> InvoiceMath.unitPrice(new BigDecimal("10.00"), 3).toPlainString());
        verdict("InvoiceMath.unitPrice(10.00, 3)", unitPrice, unitPrice.equals("3.33"), "3 for 10.00 is 3.33 each");
        if (!unitPrice.equals("3.33")) {
            hit.add("unitPrice");
        }

        if (hit.isEmpty()) {
            results.add("RESULT: OK. percentOf, isPaidInFull, ChargeKey and unitPrice all give the right answer.");
        } else {
            String names = hit.size() == 1 ? hit.get(0)
                    : String.join(", ", hit.subList(0, hit.size() - 1)) + " and " + hit.get(hit.size() - 1);
            results.add("RESULT: " + hit.size() + (hit.size() == 1 ? " TRAP. " : " TRAPS. ") + names
                    + (hit.size() == 1 ? " gives a wrong answer or throws." : " give a wrong answer or throw."));
        }
    }

    private static String attempt(Supplier<String> call) {
        try {
            return call.get();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    private static void fact(String what, String value) {
        System.out.printf("   %-60s %s%n", what, value);
    }

    private static void verdict(String what, String value, boolean right, String why) {
        System.out.printf("   %-60s %s   %s (%s)%n", what, value, right ? "RIGHT" : "WRONG", why);
    }

    // ---------------------------------------------------------------------------------------------
    // vat: where and how to round

    private void vat() throws Exception {
        String lines = """
                [{"description":"Espresso","unitPrice":"0.99","quantity":1},
                 {"description":"Espresso","unitPrice":"0.99","quantity":1},
                 {"description":"Espresso","unitPrice":"0.99","quantity":1}]""";
        Http.Response perLine = http.post("/api/invoices/quote",
                "{\"vatRate\":\"0.20\",\"vatRounding\":\"PER_LINE\",\"lines\":" + lines + "}");
        if (perLine.status() != 200) {
            System.out.println("POST /api/invoices/quote: " + perLine.status() + " " + Http.shorten(perLine.body(), 150));
            results.add("RESULT: ERROR. The quote was answered with " + perLine.status() + ".");
            return;
        }
        RoundingMode mode = RoundingMode.valueOf(perLine.get("roundingMode").asString());
        System.out.println();
        System.out.println("Scenario: vat | 3 x 0.99 at 20% VAT, then 9.90 at 15% and its credit note. Rounding mode: " + mode);

        Http.Response onTotal = http.post("/api/invoices/quote",
                "{\"vatRate\":\"0.20\",\"vatRounding\":\"ON_TOTAL\",\"lines\":" + lines + "}");
        BigDecimal perLineVat = printQuote("PER_LINE", perLine);
        BigDecimal onTotalVat = printQuote("ON_TOTAL", onTotal);
        BigDecimal linesAddUpTo = sumOfLineVat(perLine);

        // The right answers, worked out here with BigDecimal and the same rounding mode.
        BigDecimal expectedPerLine = new BigDecimal("0.198").setScale(2, mode).multiply(BigDecimal.valueOf(3));
        BigDecimal expectedOnTotal = new BigDecimal("0.594").setScale(2, mode);

        Http.Response invoice = http.post("/api/invoices/quote", """
                {"vatRate":"0.15","vatRounding":"PER_LINE","lines":[{"description":"Notebook","unitPrice":"9.90","quantity":1}]}""");
        Http.Response creditNote = http.post("/api/invoices/quote", """
                {"vatRate":"0.15","vatRounding":"PER_LINE","lines":[{"description":"Notebook, returned","unitPrice":"-9.90","quantity":1}]}""");
        BigDecimal invoiceVat = Http.amount(invoice.get("vat"));
        BigDecimal creditVat = Http.amount(creditNote.get("vat"));
        System.out.println();
        System.out.println("Invoice      1 x  9.90 at 15%: VAT " + invoiceVat.toPlainString() + "   (exactly 1.485)");
        System.out.println("Credit note  1 x -9.90 at 15%: VAT " + creditVat.toPlainString() + "   (exactly -1.485)");
        System.out.println("Together:                      VAT " + invoiceVat.add(creditVat).toPlainString());

        if (linesAddUpTo != null && linesAddUpTo.compareTo(perLineVat) != 0) {
            results.add("RESULT: LINES DO NOT ADD UP. With PER_LINE the VAT on the lines adds up to "
                    + linesAddUpTo.toPlainString() + ", the invoice says " + perLineVat.toPlainString() + ".");
        }
        if (perLineVat.compareTo(expectedPerLine) != 0 || onTotalVat.compareTo(expectedOnTotal) != 0) {
            results.add("RESULT: RULE IGNORED. PER_LINE should give " + expectedPerLine.toPlainString() + " and ON_TOTAL "
                    + expectedOnTotal.toPlainString() + ". The app gave " + perLineVat.toPlainString() + " and "
                    + onTotalVat.toPlainString() + ".");
        }
        if (invoiceVat.add(creditVat).signum() != 0) {
            results.add("RESULT: CREDIT NOTE DOES NOT CANCEL. The invoice has " + invoiceVat.toPlainString()
                    + " of VAT, its credit note " + creditVat.toPlainString() + ".");
        }
        if (results.isEmpty()) {
            results.add("RESULT: OK. PER_LINE " + perLineVat.toPlainString() + " (the lines add up), ON_TOTAL "
                    + onTotalVat.toPlainString() + ", and the credit note cancels the invoice exactly.");
        }
    }

    private static BigDecimal printQuote(String rule, Http.Response quote) {
        System.out.println();
        System.out.println(rule + "   POST /api/invoices/quote  {\"vatRate\":\"0.20\",\"vatRounding\":\"" + rule + "\",...}");
        System.out.printf("  %-10s %8s %8s %8s%n", "", "net", "vat", "gross");
        for (JsonNode line : quote.json().get("lines")) {
            System.out.printf("  %-10s %8s %8s %8s%n", line.get("description").asString(),
                    text(line.get("net")), text(line.get("vat")), text(line.get("gross")));
        }
        System.out.printf("  %-10s %8s %8s %8s%n", "invoice", text(quote.get("net")), text(quote.get("vat")),
                text(quote.get("gross")));
        return Http.amount(quote.get("vat"));
    }

    /** The VAT on the lines added up, or null when the lines carry no VAT. */
    private static BigDecimal sumOfLineVat(Http.Response quote) {
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonNode line : quote.json().get("lines")) {
            BigDecimal vat = Http.amount(line.get("vat"));
            if (vat == null) {
                return null;
            }
            sum = sum.add(vat);
        }
        return sum;
    }

    private static String text(JsonNode node) {
        BigDecimal amount = Http.amount(node);
        return amount == null ? "-" : amount.toPlainString();
    }

    // ---------------------------------------------------------------------------------------------
    // split: share a bill without losing a cent

    private void split() throws Exception {
        BigDecimal amount = options.amount() == null ? new BigDecimal("100.00") : options.amount();
        String currency = options.currency();
        int people = options.people();
        System.out.println();
        System.out.println("Scenario: split | " + amount.toPlainString() + " " + currency + " between " + people + " people");
        System.out.println();

        String body = "{\"amount\":\"" + amount.toPlainString() + "\",\"currency\":\"" + currency + "\",\"people\":" + people + "}";
        System.out.println("POST /api/bills/split  " + body);
        Http.Response response = http.post("/api/bills/split", body);
        System.out.println("     " + response.status() + " " + Http.shorten(response.body(), 200));
        if (response.status() != 200) {
            results.add(refusedOrError(response, "The split"));
            return;
        }
        List<BigDecimal> parts = new ArrayList<>();
        response.get("parts").forEach(part -> parts.add(Http.amount(part)));
        BigDecimal sum = parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        int decimals = java.util.Currency.getInstance(currency).getDefaultFractionDigits();
        BigDecimal largest = parts.stream().max(BigDecimal::compareTo).orElseThrow();
        BigDecimal smallest = parts.stream().min(BigDecimal::compareTo).orElseThrow();

        System.out.println();
        List<String> shown = parts.stream().limit(10).map(BigDecimal::toPlainString).toList();
        System.out.println("Parts:            " + String.join(" + ", shown) + (parts.size() > 10 ? " + ..." : ""));
        System.out.println("They add up to:   " + sum.toPlainString() + " " + currency);
        System.out.println("The bill:         " + amount.toPlainString() + " " + currency + "   (" + currency + " has "
                + decimals + (decimals == 1 ? " decimal)" : " decimals)"));

        if (sum.compareTo(amount) != 0) {
            results.add("RESULT: OFF BY " + amount.subtract(sum).abs().toPlainString() + ". The parts add up to "
                    + sum.toPlainString() + ", the bill is " + amount.toPlainString() + ".");
        }
        if (parts.stream().anyMatch(part -> part.stripTrailingZeros().scale() > decimals)) {
            results.add("RESULT: WRONG DECIMALS. " + currency + " has " + decimals + " decimals, but a part is "
                    + largest.toPlainString() + ".");
        }
        if (largest.subtract(smallest).compareTo(BigDecimal.ONE.movePointLeft(decimals)) > 0) {
            results.add("RESULT: UNFAIR. The largest part is " + largest.toPlainString() + ", the smallest "
                    + smallest.toPlainString() + ".");
        }
        if (results.isEmpty()) {
            results.add("RESULT: OK. " + String.join(" + ", shown) + (parts.size() > 10 ? " + ..." : "") + " = "
                    + amount.toPlainString() + " " + currency + ".");
        }
    }

    // ---------------------------------------------------------------------------------------------
    // json: what goes over the wire

    private void json() throws Exception {
        System.out.println();
        System.out.println("Scenario: json | what the API sends, what a JavaScript client reads, what it accepts");

        System.out.println();
        Http.Response small = step("POST /api/payments", "/api/payments", "{\"amount\":\"0.10\"}");
        Http.Response big = step("POST /api/payments", "/api/payments", "{\"amount\":\"12345678901234567.89\"}");
        Http.Response quote = step("POST /api/invoices/quote", "/api/invoices/quote",
                "{\"vatRate\":\"0.25\",\"lines\":[{\"description\":\"Chair\",\"unitPrice\":\"80.00\",\"quantity\":1}]}");
        Http.Response sum = step("POST /api/payments", "/api/payments", "{\"amount\":0.30000000000000004}");

        JsonNode bigAmount = big.get("amount");
        JsonNode gross = quote.get("gross");
        System.out.println();
        System.out.println("Payment of \"0.10\":  \"amount\" is sent as a JSON " + kind(small.get("amount")));
        if (bigAmount != null) {
            String wire = Http.raw(big.body(), "amount");
            System.out.println("Payment of \"12345678901234567.89\":  \"amount\" on the wire: " + wire
                    + "\n                                     "
                    + "   JavaScript's JSON.parse reads: "
                    + (bigAmount.isNumber() ? Http.asJavaScriptReadsIt(wire) : wire + " (a string: every digit kept)"));

        }
        if (gross != null) {
            System.out.println("Quote of 80.00 + 25% VAT:  \"gross\" on the wire: " + Http.raw(quote.body(), "gross"));
        }
        String stored = sum.status() == 201
                ? jdbc.queryForObject("select amount::text from payment where id = ?", String.class, sum.get("id").asLong())
                : null;
        System.out.println("Payment of 0.30000000000000004 (what 0.1 + 0.2 gives in JavaScript): "
                + sum.status() + (stored == null ? "" : ", stored in Postgres as " + stored));

        if (small.get("amount") != null && small.get("amount").isNumber()) {
            results.add("RESULT: MONEY AS JSON NUMBERS. A JavaScript client reads every JSON number as a 64-bit double.");
        }
        if (bigAmount != null) {
            BigDecimal back = Http.amount(bigAmount);
            String jsSees = bigAmount.isNumber() ? Http.asJavaScriptReadsIt(Http.raw(big.body(), "amount")) : back.toPlainString();
            if (back.compareTo(new BigDecimal("12345678901234567.89")) != 0 || !jsSees.equals("12345678901234567.89")) {
                results.add("RESULT: PRECISION LOST. 12345678901234567.89 was sent, a JavaScript client reads " + jsSees + ".");
            }
        }
        if (gross != null && Http.raw(quote.body(), "gross").toUpperCase(Locale.ROOT).contains("E")) {
            results.add("RESULT: EXPONENT. The invoice total went out as " + Http.raw(quote.body(), "gross") + ".");
        }
        if (sum.status() == 201) {
            results.add("RESULT: ACCEPTED 0.30000000000000004. The API took an amount with 17 decimals and stored " + stored + ".");
        }
        if (results.isEmpty()) {
            results.add("RESULT: OK. Money goes out as strings with 2 decimals, comes back exactly, and"
                    + " 0.30000000000000004 is refused with a " + sum.status() + ".");
        }
    }

    private static String kind(JsonNode node) {
        if (node == null) {
            return "(missing)";
        }
        return node.isNumber() ? "number: " + node.decimalValue() : "string: \"" + node.asString() + "\"";
    }

    // ---------------------------------------------------------------------------------------------

    private static Options parse(String[] args) {
        String scenario = "payments";
        int count = 1000;
        BigDecimal amount = null;
        String currency = "EUR";
        int people = 3;
        RoundingMode roundingMode = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> {
                    scenario = value(args, ++i, arg).toLowerCase(Locale.ROOT);
                    if (!SCENARIOS.contains(scenario)) {
                        throw new IllegalArgumentException("--scenario must be one of " + String.join(" | ", SCENARIOS) + ", got: " + scenario);
                    }
                }
                case "--count" -> count = number(value(args, ++i, arg), arg, 1, 10_000);
                case "--amount" -> amount = decimal(value(args, ++i, arg), arg);
                case "--currency" -> currency = currency(value(args, ++i, arg));
                case "--people" -> people = number(value(args, ++i, arg), arg, 1, 1_000);
                case "--rounding-mode" -> roundingMode = roundingMode(value(args, ++i, arg));
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        return new Options(scenario, count, amount, currency, people, roundingMode);
    }

    private static String value(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[index];
    }

    private static int number(String value, String option, int min, int max) {
        try {
            int number = Integer.parseInt(value);
            if (number < min || number > max) {
                throw new NumberFormatException();
            }
            return number;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(option + " must be a number from " + min + " to " + max + ", got: " + value);
        }
    }

    private static BigDecimal decimal(String value, String option) {
        try {
            BigDecimal amount = new BigDecimal(value);
            if (amount.signum() <= 0) {
                throw new NumberFormatException();
            }
            return amount;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(option + " must be an amount more than 0, like 0.10, got: " + value);
        }
    }

    private static String currency(String value) {
        try {
            return java.util.Currency.getInstance(value.toUpperCase(Locale.ROOT)).getCurrencyCode();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("--currency must be an ISO 4217 code like EUR, JPY or BHD, got: " + value);
        }
    }

    private static RoundingMode roundingMode(String value) {
        try {
            return RoundingMode.valueOf(value.toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("--rounding-mode must be HALF_UP, HALF_EVEN, HALF_DOWN, UP, DOWN, CEILING or FLOOR, got: " + value);
        }
    }

    private static void printHelp() {
        System.out.println("Usage: ./demo [options]        (Windows: .\\demo [options])");
        System.out.println();
        System.out.println("  --scenario <name>       " + String.join(" | ", SCENARIOS) + " (default: payments)");
        System.out.println("                            payments  many small payments and the daily total");
        System.out.println("                            refund    19.99 captured, refunded as 10.00 + 9.99");
        System.out.println("                            traps     the BigDecimal mistakes: constructor, equals, divide");
        System.out.println("                            vat       VAT rounded per line or on the total, and a credit note");
        System.out.println("                            split     a bill shared between people");
        System.out.println("                            json      what the API sends and accepts, and what JavaScript reads");
        System.out.println("                            all       every scenario, then a summary");
        System.out.println("  --count <n>             payments: how many payments (default: 1000)");
        System.out.println("  --amount <x>            payments: the amount of each one (default: 0.10)");
        System.out.println("                          split: the bill (default: 100.00)");
        System.out.println("  --currency <code>       split: EUR, JPY, BHD, ... (default: EUR)");
        System.out.println("  --people <n>            split: how many people share the bill (default: 3)");
        System.out.println("  --rounding-mode <mode>  vat: HALF_UP or HALF_EVEN, ... (default: billing.vat.rounding-mode)");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --count 10");
        System.out.println("  ./demo --scenario split --amount 1000 --currency JPY");
        System.out.println("  ./demo --scenario vat --rounding-mode HALF_EVEN");
    }
}
