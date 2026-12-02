package com.amigoscode.money.demo;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/** Sends real HTTP requests to the application and reads the JSON it sends back, exactly. */
final class Http {

    /** A response, and its body parsed. JSON numbers are read as BigDecimal, with every digit the server sent. */
    record Response(int status, String body, JsonNode json) {

        JsonNode get(String field) {
            return json == null ? null : json.get(field);
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final String baseUrl;

    Http(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    Response post(String path, String json) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build());
    }

    Response get(String path) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build());
    }

    private Response send(HttpRequest request) throws Exception {
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        JsonNode json;
        try {
            json = JSON.readTree(response.body());
        } catch (RuntimeException e) {
            json = null;
        }
        return new Response(response.statusCode(), response.body(), json);
    }

    /** An amount from the JSON, whether the server sent it as a number (0.1) or as a string ("0.10"). */
    static BigDecimal amount(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isNumber() ? node.decimalValue() : new BigDecimal(node.asString());
    }

    /**
     * What JSON.parse in a browser or in Node.js makes of a JSON number: a 64-bit double, printed
     * the way JavaScript prints numbers. "12345678901234567.89" becomes 12345678901234568.
     */
    static String asJavaScriptReadsIt(String jsonNumber) {
        double value = Double.parseDouble(jsonNumber);
        return new BigDecimal(Double.toString(value)).stripTrailingZeros().toPlainString();
    }

    /**
     * The value of a field exactly as it appears in the JSON text, 1.2345678901234568E16 or "0.10"
     * with its quotes. If the field appears more than once, the last one: the invoice total comes
     * after the lines.
     */
    static String raw(String body, String field) {
        Matcher matcher = Pattern.compile("\"" + field + "\"\\s*:\\s*(\"[^\"]*\"|[^,}\\]]+)")
                .matcher(body == null ? "" : body);
        String last = "";
        while (matcher.find()) {
            last = matcher.group(1).strip();
        }
        return last;
    }

    /** The body on one line, cut to a readable length. */
    static String shorten(String body, int max) {
        String oneLine = body == null ? "" : body.replaceAll("\\s+", " ");
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max) + "...";
    }
}
