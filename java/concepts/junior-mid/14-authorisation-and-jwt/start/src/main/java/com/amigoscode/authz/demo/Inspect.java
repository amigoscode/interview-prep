package com.amigoscode.authz.demo;

import com.amigoscode.authz.demo.App.Reply;
import com.amigoscode.authz.login.UserAccounts;
import com.amigoscode.authz.login.UserAccounts.UserAccount;
import com.amigoscode.authz.security.Caller;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.crypto.MACVerifier;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes one token apart: header, claims, expiry, whether the signature matches, what Spring
 * Security makes of it, and which invoices it can see compared with which exist. Only sends GET
 * requests, so it changes nothing. Run it with ./inspect (or .\inspect on Windows).
 */
public final class Inspect {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Map<String, String> MEANING = Map.of(
            "iss", "issuer: who made the token",
            "sub", "subject: who the token is about",
            "merchant_id", "which merchant this user works for",
            "roles", "what this user may do",
            "iat", "issued at",
            "nbf", "not valid before",
            "exp", "expires at");

    private record Options(String user, String token, boolean expired, boolean algNone, String edit) {
    }

    public static void main(String[] args) {
        Options options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException e) {
            System.out.println(App.ascii(e.getMessage()));
            System.out.println();
            printHelp();
            return;
        }
        if (options == null) {
            printHelp();
            return;
        }
        try (App app = App.start(false)) {
            if (app != null) {
                run(app, options);
            }
        }
    }

    private static void run(App app, Options options) {
        Integer invoices = app.jdbc().queryForObject("select count(*) from invoice", Integer.class);
        if (invoices == null || invoices == 0) {
            app.resetData();
            System.out.println();
            System.out.println("(The invoice table was empty, so the six starting invoices were loaded.)");
        }

        printUsers(app);

        String token;
        String origin;
        if (options.token() != null) {
            token = options.token().strip();
            origin = "the token given with --token";
        } else {
            UserAccount user = app.bean(UserAccounts.class).find(options.user())
                    .orElseThrow(() -> new IllegalArgumentException("No user " + options.user()));
            Forge forge = new Forge(app.jwtProperties());
            if (options.expired()) {
                token = forge.expired(user.username(), user.merchantId(), user.roles());
                origin = user.username() + "'s claims, signed with the real key, expired an hour ago";
            } else if (options.algNone()) {
                token = forge.unsigned(forge.claims(user.username(), user.merchantId(), user.roles()));
                origin = user.username() + "'s claims with alg none and no signature";
            } else {
                token = app.login(user.username());
                origin = "POST /login as " + user.username();
            }
            if (options.edit() != null) {
                String[] edit = options.edit().split("=", 2);
                token = Forge.withClaimChanged(token, edit[0], edit[1]);
                origin += ", then " + edit[0] + " edited to " + edit[1] + " (the signature was not redone)";
            }
        }

        System.out.println();
        System.out.println("TOKEN (" + App.ascii(origin) + ")");
        System.out.println("  " + App.ascii(token));
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) {
            System.out.println();
            System.out.println("  Not a JWT: a JWT is three base64url parts separated by dots, header.payload.signature.");
            System.out.println("  This has " + parts.length + " part" + (parts.length == 1 ? "" : "s") + ".");
        }
        JsonNode payload = null;
        if (parts.length == 3) {
            System.out.println();
            System.out.println("HEADER (part 1, base64url-decoded: no key needed, anyone can do this)");
            JsonNode header = decode(parts[0]);
            System.out.println("  " + (header == null ? "(not base64url JSON)" : App.ascii(header.toString())));

            System.out.println();
            System.out.println("PAYLOAD (part 2, base64url-decoded: no key needed, anyone can do this)");
            payload = decode(parts[1]);
            if (payload == null) {
                System.out.println("  (not base64url JSON)");
            } else {
                System.out.println("  " + App.ascii(payload.toString()));
                System.out.println();
                printClaims(payload);
            }

            System.out.println();
            System.out.println("SIGNATURE (part 3)");
            System.out.println("  " + signature(token, parts, app));
        }

        System.out.println();
        System.out.println("WHAT SPRING SECURITY MAKES OF IT (the application's own JwtDecoder and JwtAuthenticationConverter)");
        Jwt jwt = null;
        try {
            jwt = app.bean(JwtDecoder.class).decode(token);
            Caller caller = Caller.of(jwt);
            List<String> authorities = app.bean(JwtAuthenticationConverter.class).convert(jwt).getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority).toList();
            System.out.println("  JwtDecoder:   ACCEPTED. Requests with this token are authenticated.");
            System.out.println("  Caller:       username " + caller.username() + ", merchant " + caller.merchantId());
            System.out.println("  Authorities:  " + (authorities.isEmpty() ? "(none)" : authorities)
                    + "   <- what hasRole(...) and hasAuthority(...) look at");
        } catch (JwtException e) {
            System.out.println("  JwtDecoder:   REFUSED. Every request with this token gets a 401.");
            System.out.println("  Reason:       " + App.ascii(String.valueOf(e.getMessage())));
        }

        printWhatItCanSee(app, token, payload, jwt != null);
    }

    private static void printUsers(App app) {
        System.out.println();
        System.out.println("USERS (table app_user. The password is only ever stored as a bcrypt hash, and never put in a token)");
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"username", "merchant_id", "roles", "password_hash"});
        app.jdbc().query("select username, merchant_id, roles, password_hash from app_user order by username",
                (row, n) -> rows.add(new String[] {row.getString(1), row.getString(2), row.getString(3),
                        row.getString(4).substring(0, Math.min(24, row.getString(4).length())) + "..."}));
        printTable(rows);
    }

    private static void printClaims(JsonNode payload) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"claim", "value", "meaning"});
        for (Map.Entry<String, JsonNode> claim : payload.properties()) {
            JsonNode value = claim.getValue();
            String text = value.isString() ? value.asString() : value.toString();
            String meaning = MEANING.getOrDefault(claim.getKey(), "");
            if (value.isNumber() && List.of("iat", "nbf", "exp").contains(claim.getKey())) {
                Instant at = Instant.ofEpochSecond(value.asLong());
                text = at + " (" + value.asLong() + ")";
                if (claim.getKey().equals("exp")) {
                    Duration left = Duration.between(Instant.now(), at);
                    meaning += left.isNegative() ? ": EXPIRED " + human(left.negated()) + " ago" : ": in " + human(left);
                }
                if (claim.getKey().equals("nbf") && at.isAfter(Instant.now())) {
                    meaning += ": NOT VALID YET, in " + human(Duration.between(Instant.now(), at));
                }
            }
            rows.add(new String[] {App.ascii(claim.getKey()), App.ascii(text), meaning});
        }
        if (!payload.has("exp")) {
            rows.add(new String[] {"exp", "(missing)", "this token never expires"});
        }
        printTable(rows);
    }

    private static String signature(String token, String[] parts, App app) {
        if (parts[2].isEmpty()) {
            JsonNode header = decode(parts[0]);
            String alg = header == null ? "?" : header.path("alg").asString("?");
            return "EMPTY. The header says alg \"" + App.ascii(alg) + "\": nothing proves who made this token.";
        }
        try {
            boolean matches = JWSObject.parse(token)
                    .verify(new MACVerifier(app.jwtProperties().secret().getBytes(StandardCharsets.UTF_8)));
            return "HMAC-SHA256 of part 1 + \".\" + part 2, with the server's key (authz.jwt.secret, not shown):\n  "
                    + (matches ? "MATCHES. This server made this token, and nobody changed it since."
                    : "DOES NOT MATCH. Made with another key, or changed after it was signed.");
        } catch (Exception e) {
            return "Cannot be checked: " + App.ascii(String.valueOf(e.getMessage()));
        }
    }

    private static void printWhatItCanSee(App app, String token, JsonNode payload, boolean accepted) {
        String merchant = payload == null ? null : payload.path("merchant_id").asString(null);
        System.out.println();
        System.out.println("INVOICES: every row that exists, and what GET /invoices/{id} answers with this token");
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"id", "merchant_id", "number", "customer", "amount", "status", "updated_by",
                "GET /invoices/{id}", ""});
        Map<String, Integer> visible = new LinkedHashMap<>();
        List<Map<String, Object>> invoices = app.jdbc().queryForList(
                "select id, merchant_id, number, customer, amount_cents, status, updated_by from invoice order by id");
        for (Map<String, Object> invoice : invoices) {
            long id = ((Number) invoice.get("id")).longValue();
            long cents = ((Number) invoice.get("amount_cents")).longValue();
            String owner = String.valueOf(invoice.get("merchant_id"));
            int status = app.get("/invoices/" + id, token).status();
            String note = "";
            if (status == 200) {
                visible.merge(owner, 1, Integer::sum);
                note = owner.equals(merchant) ? "visible" : "visible  <- NOT this token's merchant";
            }
            rows.add(new String[] {String.valueOf(id), owner, String.valueOf(invoice.get("number")),
                    App.ascii(String.valueOf(invoice.get("customer"))), String.format("%d.%02d", cents / 100, cents % 100),
                    String.valueOf(invoice.get("status")), App.ascii(String.valueOf(invoice.get("updated_by"))),
                    String.valueOf(status), note});
        }
        printTable(rows);

        int seen = visible.values().stream().mapToInt(Integer::intValue).sum();
        System.out.println();
        System.out.println("  This token can read " + seen + " of the " + invoices.size() + " invoices that exist"
                + (visible.isEmpty() ? "." : ": " + visible.entrySet().stream()
                .map(entry -> entry.getValue() + " of " + entry.getKey()).reduce((a, b) -> a + ", " + b).orElse("") + "."));
        if (!accepted) {
            System.out.println("  (Nothing at all: the token was refused, so every request is a 401.)");
        }

        System.out.println();
        System.out.println("THE LIST ENDPOINTS with this token");
        for (String path : List.of("/invoices", "/invoices?merchantId=merchant-b", "/admin/invoices")) {
            Reply reply = app.get(path, token);
            System.out.printf("  GET %-34s %d  %s%n", path, reply.status(), App.whose(reply.json()));
        }
        System.out.println();
    }

    private static JsonNode decode(String part) {
        try {
            return JSON.readTree(new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String human(Duration duration) {
        long seconds = duration.toSeconds();
        if (seconds < 60) {
            return seconds + " s";
        }
        if (seconds < 3600) {
            return (seconds / 60) + " min " + (seconds % 60) + " s";
        }
        return (seconds / 3600) + " h " + (seconds % 3600 / 60) + " min";
    }

    /** Prints rows as a plain text table. The first row is the header. */
    private static void printTable(List<String[]> rows) {
        int[] widths = new int[rows.getFirst().length];
        for (String[] row : rows) {
            for (int c = 0; c < row.length; c++) {
                widths[c] = Math.max(widths[c], row[c].length());
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder("  ");
            for (int c = 0; c < widths.length; c++) {
                line.append(String.format("%-" + Math.max(1, widths[c]) + "s", rows.get(r)[c])).append("  ");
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

    private static Options parse(String[] args) {
        String user = "alice";
        String token = null;
        boolean expired = false;
        boolean algNone = false;
        String edit = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--user" -> user = value(args, ++i, "--user");
                case "--token" -> token = value(args, ++i, "--token");
                case "--expired" -> expired = true;
                case "--alg-none" -> algNone = true;
                case "--edit" -> {
                    edit = value(args, ++i, "--edit");
                    if (!edit.matches("[a-z_]+=.*")) {
                        throw new IllegalArgumentException("--edit needs claim=value, for example --edit merchant_id=merchant-b");
                    }
                }
                default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
            }
        }
        if (!List.of("alice", "bob", "admin").contains(user)) {
            throw new IllegalArgumentException("--user must be alice, bob or admin, got: " + user);
        }
        if (token != null && (expired || algNone || edit != null)) {
            throw new IllegalArgumentException("--token cannot be combined with --expired, --alg-none or --edit");
        }
        return new Options(user, token, expired, algNone, edit);
    }

    private static String value(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[index];
    }

    private static void printHelp() {
        System.out.println("Usage: ./inspect [options]        (Windows: .\\inspect [options])");
        System.out.println();
        System.out.println("  --user <name>           alice (default), bob or admin: logs in and inspects that token");
        System.out.println("  --expired               the same claims, signed with the real key, expired an hour ago");
        System.out.println("  --alg-none              the same claims with alg none and no signature");
        System.out.println("  --edit <claim>=<value>  change one claim after signing, for example --edit merchant_id=merchant-b");
        System.out.println("  --token <jwt>           inspect any token, for example one copied from ./demo --bodies");
        System.out.println();
        System.out.println("Only sends GET requests: it changes nothing. ./demo puts the starting data back.");
    }

    private Inspect() {
    }
}
