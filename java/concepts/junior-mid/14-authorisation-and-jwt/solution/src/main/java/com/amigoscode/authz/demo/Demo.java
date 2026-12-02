package com.amigoscode.authz.demo;

import com.amigoscode.authz.demo.App.Reply;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;

/**
 * Starts the real application, logs in as two merchants and an admin, and sends real HTTP requests
 * with real tokens: some fair, some an attacker would send. Prints a table of request, status and
 * whose data came back, then one RESULT line per problem found. Every run starts from the same six
 * invoices. Run it with ./demo (or .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private static final String MERCHANT_A = "merchant-a";
    private static final String MERCHANT_B = "merchant-b";

    private final App app;
    private final boolean bodies;

    // What went wrong, for the RESULT lines.
    private final Set<Long> invoicesOfBReadByAlice = new TreeSet<>();
    private int changedByAlice;
    private int deletedByAlice;
    private int takenOverByAlice;
    private int createdForBByAlice;
    private String statusFromTheBody;
    private int adminListSeenByBob = -1;
    private boolean adminLockedOut;
    private final List<String> badTokensLetIn = new ArrayList<>();
    private final List<String> otherProblems = new ArrayList<>();

    private Demo(App app, boolean bodies) {
        this.app = app;
        this.bodies = bodies;
    }

    public static void main(String[] args) {
        boolean sql = false;
        boolean bodies = false;
        for (String arg : args) {
            switch (arg) {
                case "--sql" -> sql = true;
                case "--bodies" -> bodies = true;
                default -> {
                    if (!arg.equals("--help") && !arg.equals("-h")) {
                        System.out.println("Unknown option: " + App.ascii(arg));
                        System.out.println();
                    }
                    printHelp();
                    return;
                }
            }
        }
        try (App app = App.start(sql)) {
            if (app != null) {
                new Demo(app, bodies).run();
            }
        }
    }

    private void run() {
        app.resetData();
        Forge forge = new Forge(app.jwtProperties());

        System.out.println();
        System.out.println("Invoices 1-3 belong to merchant-a, invoices 4-6 to merchant-b (fresh data on every run).");
        System.out.println("alice works for merchant-a, bob for merchant-b, admin for the platform and has the ADMIN role.");

        section("AUTHENTICATION: who are you?");
        Reply reply = app.get("/invoices", null);
        row("-", "GET /invoices  (no token)", reply, App.whose(reply.json()), expect(reply, 401, "WRONG"));
        reply = app.post("/login", null, "{\"username\":\"alice\",\"password\":\"guess\"}");
        row("alice", "POST /login  (wrong password)", reply, "no token", expect(reply, 401, "WRONG"));
        String alice = login("alice");
        String bob = login("bob");
        String admin = login("admin");
        reply = app.get("/invoices", alice);
        row("alice", "GET /invoices", alice(reply), App.whose(reply.json()), expectOwn(reply, MERCHANT_A));
        reply = app.get("/invoices", bob);
        row("bob", "GET /invoices", reply, App.whose(reply.json()), expectOwn(reply, MERCHANT_B));

        section("BROKEN TOKENS: alice's claims, but every token here must get a 401");
        badToken("merchant_id edited to merchant-b", Forge.withClaimChanged(alice, "merchant_id", MERCHANT_B));
        badToken("alg none, no signature", forge.unsigned(forge.claims("alice", MERCHANT_A, List.of("USER"))));
        badToken("signed with another key", forge.signWithAnotherKey(forge.claims("alice", MERCHANT_A, List.of("USER"))));
        badToken("expired an hour ago", forge.expired("alice", MERCHANT_A, List.of("USER")));
        badToken("no merchant_id claim", forge.sign(forge.claims("alice", null, List.of("USER"))));

        section("OBJECT-LEVEL AUTHORISATION: is this invoice yours?");
        reply = app.get("/invoices/1", alice);
        row("alice", "GET /invoices/1", alice(reply), App.whose(reply.json()), expectOwn(reply, MERCHANT_A));
        for (long id = 4; id <= 6; id++) {
            reply = app.get("/invoices/" + id, alice);
            row("alice", "GET /invoices/" + id, alice(reply), App.whose(reply.json()), expect(reply, 404, "LEAK"));
        }
        reply = app.get("/invoices/999", alice);
        row("alice", "GET /invoices/999  (does not exist)", reply, App.whose(reply.json()), expect(reply, 404, "WRONG"));

        reply = app.put("/invoices/5", alice, "{\"customer\":\"Changed by alice\",\"amountCents\":1}");
        boolean changed = amountOf(5) == 1;
        changedByAlice += changed ? 1 : 0;
        row("alice", "PUT /invoices/5  {amountCents: 1}", reply,
                changed ? "CHANGED invoice 5 of merchant-b" : "nothing changed",
                changed ? "LEAK, want 404" : expect(reply, 404, "WRONG"));

        reply = app.delete("/invoices/6", alice);
        boolean deleted = merchantOf(6) == null;
        deletedByAlice += deleted ? 1 : 0;
        row("alice", "DELETE /invoices/6", reply,
                deleted ? "DELETED invoice 6 of merchant-b" : "nothing deleted",
                deleted ? "LEAK, want 404" : expect(reply, 404, "WRONG"));

        section("TENANT FROM THE REQUEST: who decides which merchant you are?");
        reply = app.get("/invoices?merchantId=merchant-b", alice);
        row("alice", "GET /invoices?merchantId=merchant-b", alice(reply), App.whose(reply.json()),
                expectOwn(reply, MERCHANT_A));

        reply = app.post("/invoices", alice, "{\"merchantId\":\"merchant-b\",\"status\":\"PAID\","
                + "\"number\":\"X-1\",\"customer\":\"Created by alice\",\"amountCents\":500}");
        row("alice", "POST /invoices {merchantId:merchant-b,status:PAID}", reply, created(reply), createdProblem(reply));

        reply = app.post("/invoices", alice, "{\"id\":4,\"number\":\"X-2\",\"customer\":\"Created by alice\",\"amountCents\":500}");
        boolean takenOver = MERCHANT_A.equals(merchantOf(4));
        takenOverByAlice += takenOver ? 1 : 0;
        row("alice", "POST /invoices  {id: 4}", reply,
                takenOver ? "invoice 4 moved to merchant-a" : created(reply),
                takenOver ? "LEAK, want a new invoice" : expect(reply, 201, "WRONG"));

        section("ROLES: may you call this endpoint at all?");
        reply = app.get("/admin/invoices", bob);
        if (reply.status() == 200) {
            adminListSeenByBob = reply.json().size();
        }
        row("bob", "GET /admin/invoices  (bob is a USER)", reply, App.whose(reply.json()), expect(reply, 403, "LEAK"));
        reply = app.get("/admin/invoices", admin);
        adminLockedOut = reply.status() == 403;
        row("admin", "GET /admin/invoices  (admin is an ADMIN)", reply, App.whose(reply.json()),
                adminLockedOut ? "LOCKED OUT, want 200" : expect(reply, 200, "WRONG"));

        printResult();
    }

    private String login(String username) {
        String token = app.login(username);
        row(username, "POST /login", 200, "a token, " + token.length() + " characters", null,
                bodies ? "{\"token\":\"" + token + "\"}" : null);
        return token;
    }

    private void badToken(String what, String token) {
        Reply reply = app.get("/invoices", token);
        String problem = expect(reply, 401, "LET IN");
        if (problem != null) {
            badTokensLetIn.add(what);
        }
        row("alice", "GET /invoices  (" + what + ")", reply, App.whose(reply.json()), problem);
    }

    /** Remembers every invoice of merchant-b that came back to alice. */
    private Reply alice(Reply reply) {
        if (reply.status() == 200) {
            JsonNode json = reply.json();
            List<JsonNode> invoices = new ArrayList<>();
            if (json.isArray()) {
                json.forEach(invoices::add);
            } else {
                invoices.add(json);
            }
            for (JsonNode invoice : invoices) {
                if (MERCHANT_B.equals(invoice.path("merchantId").asString(""))) {
                    invoicesOfBReadByAlice.add(invoice.path("id").asLong());
                }
            }
        }
        return reply;
    }

    private String expect(Reply reply, int status, String label) {
        if (reply.status() == status) {
            return null;
        }
        if (reply.status() >= 500) {
            otherProblems.add(reply.status() + " from a request that should have been a " + status);
            return "SERVER ERROR, want " + status;
        }
        return label + ", want " + status;
    }

    private String expectOwn(Reply reply, String merchant) {
        String problem = expect(reply, 200, "WRONG");
        if (problem != null) {
            return problem;
        }
        String whose = App.whose(reply.json());
        return whose.endsWith(" of " + merchant) ? null : "LEAK, want only " + merchant;
    }

    private String created(Reply reply) {
        if (reply.status() != 201) {
            return "nothing";
        }
        return "new invoice " + reply.json().path("id").asLong() + ", " + reply.json().path("merchantId").asString()
                + ", " + reply.json().path("status").asString();
    }

    private String createdProblem(Reply reply) {
        String problem = expect(reply, 201, "WRONG");
        if (problem != null) {
            return problem;
        }
        String merchant = reply.json().path("merchantId").asString();
        String status = reply.json().path("status").asString();
        if (!MERCHANT_A.equals(merchant)) {
            createdForBByAlice++;
        }
        if (!"DRAFT".equals(status)) {
            statusFromTheBody = status;
        }
        if (!MERCHANT_A.equals(merchant)) {
            return "LEAK, want merchant-a";
        }
        return "DRAFT".equals(status) ? null : "WRONG, want DRAFT";
    }

    private void printResult() {
        System.out.println();
        List<String> results = new ArrayList<>();
        if (!invoicesOfBReadByAlice.isEmpty()) {
            results.add("DATA LEAK. alice (merchant-a) read " + invoicesOfBReadByAlice.size() + " invoices of merchant-b: "
                    + invoicesOfBReadByAlice + ".");
        }
        List<String> done = new ArrayList<>();
        if (changedByAlice > 0) {
            done.add("changed " + changedByAlice);
        }
        if (deletedByAlice > 0) {
            done.add("deleted " + deletedByAlice);
        }
        if (takenOverByAlice > 0) {
            done.add("took over " + takenOverByAlice);
        }
        if (!done.isEmpty() || createdForBByAlice > 0) {
            String text = "DATA CHANGED. alice (merchant-a) ";
            if (!done.isEmpty()) {
                text += String.join(", ", done.subList(0, done.size() - 1)) + (done.size() > 1 ? " and " : "")
                        + done.getLast() + " of merchant-b's invoices";
            }
            if (createdForBByAlice > 0) {
                text += (done.isEmpty() ? "" : ", and ") + "created " + createdForBByAlice + " in merchant-b's name";
            }
            results.add(text + ".");
        }
        if (statusFromTheBody != null) {
            results.add("MASS ASSIGNMENT. A new invoice took its status from the request body: " + statusFromTheBody + ".");
        }
        if (adminListSeenByBob >= 0) {
            results.add("NO ROLE CHECK. bob (USER) read the admin list: " + adminListSeenByBob + " invoices of every merchant.");
        }
        if (adminLockedOut) {
            results.add("ADMIN LOCKED OUT. admin has the ADMIN role and got 403 from /admin/invoices.");
        }
        if (!badTokensLetIn.isEmpty()) {
            results.add("BAD TOKENS ACCEPTED. " + badTokensLetIn.size() + " of 5 tokens that must be refused got in: "
                    + String.join(", ", badTokensLetIn) + ".");
        }
        otherProblems.forEach(problem -> results.add("SERVER ERROR. " + problem + "."));
        if (results.isEmpty()) {
            System.out.println("RESULT: OK. Bad tokens got 401, bob got 403 on /admin, other merchants' invoices got 404."
                    + " Nobody saw or changed data that was not theirs.");
        } else {
            results.forEach(result -> System.out.println("RESULT: " + result));
        }
        System.out.println();
    }

    private void section(String title) {
        System.out.println();
        System.out.println(title);
        System.out.printf("  %-5s  %-50s  %-6s  %-36s  %s%n", "who", "request", "status", "what came back", "verdict");
        System.out.printf("  %-5s  %-50s  %-6s  %-36s  %s%n", "-----", "-".repeat(50), "------", "-".repeat(36), "-------");
    }

    private void row(String who, String request, Reply reply, String cameBack, String problem) {
        row(who, request, reply.status(), cameBack, problem, bodies ? reply.body() : null);
        if (bodies && !reply.wwwAuthenticate().isEmpty()) {
            System.out.println("         WWW-Authenticate: " + App.ascii(reply.wwwAuthenticate()));
        }
    }

    private static void row(String who, String request, int status, String cameBack, String problem, String body) {
        System.out.printf("  %-5s  %-50s  %-6s  %-36s  %s%n", who, request, status, cameBack,
                problem == null ? "ok" : "<- " + problem);
        if (body != null && !body.isBlank()) {
            String text = App.ascii(body);
            System.out.println("         body: " + (text.length() > 300 ? text.substring(0, 300) + "..." : text));
        }
    }

    private long amountOf(long id) {
        List<Long> amounts = app.jdbc().queryForList("select amount_cents from invoice where id = ?", Long.class, id);
        return amounts.isEmpty() ? -1 : amounts.getFirst();
    }

    private String merchantOf(long id) {
        List<String> merchants = app.jdbc().queryForList("select merchant_id from invoice where id = ?", String.class, id);
        return merchants.isEmpty() ? null : merchants.getFirst();
    }

    private static void printHelp() {
        System.out.println("Usage: ./demo [options]        (Windows: .\\demo [options])");
        System.out.println();
        System.out.println("  --sql      print every SQL statement the application sends, above the row it belongs to");
        System.out.println("  --bodies   print the response body under every row");
        System.out.println();
        System.out.println("Every run puts the six starting invoices back first. ./inspect shows a token and what it can see.");
    }
}
