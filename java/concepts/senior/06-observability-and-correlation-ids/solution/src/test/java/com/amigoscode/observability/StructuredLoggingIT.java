package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.observability.orders.OrderService;
import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.support.IntegrationTest;
import com.amigoscode.observability.support.LogCapture.Line;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Task 5. What the console prints, line by line, read the way a log shipper (Filebeat, Fluent Bit,
 * the OpenTelemetry Collector...) reads it: one line is one event.
 */
@Tag("task5")
class StructuredLoggingIT extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("Every console line of an order is one JSON object")
    void everyLineIsJson() throws Exception {
        order("user-51", "keyboard", 1, VISA, "it-json");

        List<Line> lines = logs.applicationLines();
        assertThat(lines).isNotEmpty();
        assertThat(lines).allSatisfy(line -> parse(line.text()));
    }

    @Test
    @DisplayName("The line of a failed order has traceId, requestId and orderId as fields of their own")
    void theFailureHasItsFields() throws Exception {
        order("user-52", "keyboard", 1, PaymentServiceStub.EXPIRED_CARD, "it-json-fields");

        Line failure = failureLine();
        JsonNode json = parse(failure.text());
        assertThat(field(json, "requestId")).as("requestId").isEqualTo("it-json-fields");
        assertThat(field(json, "orderId")).as("orderId").isEqualTo(failure.orderId()).isNotNull();
        assertThat(field(json, "traceId")).as("traceId").isNotNull().matches("[0-9a-f]{32}");
    }

    @Test
    @DisplayName("A stack trace stays inside its JSON line: one line, with the exception in a field")
    void theStackTraceIsInsideTheLine() throws Exception {
        order("user-53", "keyboard", 1, PaymentServiceStub.EXPIRED_CARD, "it-json-stack");

        String text = failureLine().text().stripTrailing();
        assertThat(text.lines().count()).as("lines printed for one log event with an exception").isEqualTo(1);
        assertThat(text).contains("PaymentDeclinedException");
    }

    private Line failureLine() {
        return logs.from(OrderService.class).stream()
                .filter(line -> line.event().getThrowableProxy() != null)
                .findFirst()
                .orElseThrow(() -> new AssertionError("OrderService logged no line with an exception"));
    }

    private static JsonNode parse(String text) {
        try {
            JsonNode json = JSON.readTree(text);
            if (json == null || !json.isObject()) {
                fail("Not a JSON object: " + firstLine(text));
            }
            return json;
        } catch (RuntimeException e) {
            fail("Not JSON: " + firstLine(text));
            return null;
        }
    }

    /** A field at the top level: "requestId" in the ecs and logstash formats, "_requestId" in gelf. */
    private static String field(JsonNode json, String name) {
        for (String key : List.of(name, "_" + name)) {
            JsonNode value = json.get(key);
            if (value != null && !value.isNull()) {
                return value.asString();
            }
        }
        return null;
    }

    private static String firstLine(String text) {
        String first = text.lines().findFirst().orElse("");
        return first.length() > 160 ? first.substring(0, 160) + "..." : first;
    }
}
