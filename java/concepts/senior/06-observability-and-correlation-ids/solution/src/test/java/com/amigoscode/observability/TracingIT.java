package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.observability.orders.OrderService;
import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.payment.PaymentServiceStub.Received;
import com.amigoscode.observability.support.IntegrationTest;
import com.amigoscode.observability.support.LogCapture.Line;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 4. The order service calls the payment service. The trace must cross that call: same
 * trace id on both sides, and one trace tree for the whole request.
 *
 * A span is recorded when it ends, and the server span ends just after the answer has been sent.
 * So the tests wait for the spans to arrive (a condition, never a timing assertion). Each test
 * finds its server spans by the user.id that OrderService puts on them.
 */
@Tag("task4")
class TracingIT extends IntegrationTest {

    @Test
    @DisplayName("The payment service receives a W3C traceparent header: 00-<trace id>-<span id>-01")
    void traceparentReachesThePaymentService() throws Exception {
        order("user-41", "keyboard", 1, VISA, "it-traceparent");

        assertThat(paymentService.received()).singleElement().satisfies(received ->
                assertThat(received.traceparent()).as("traceparent").isNotNull()
                        .matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01"));
    }

    @Test
    @DisplayName("The payment service's lines carry the same trace id as the order service's lines")
    void bothServicesLogTheSameTraceId() throws Exception {
        order("user-42", "keyboard", 1, VISA, "it-same-trace");

        Set<String> orderService = traceIds(logs.from(OrderService.class));
        Set<String> paymentServiceIds = traceIds(logs.from(PaymentServiceStub.LOGGER));
        assertThat(orderService).as("trace ids in the order service's lines").hasSize(1).doesNotContain("(none)");
        assertThat(paymentServiceIds).as("trace ids in the payment service's lines").isEqualTo(orderService);
    }

    @Test
    @DisplayName("The payment service receives the request's X-Request-Id")
    void requestIdReachesThePaymentService() throws Exception {
        order("user-43", "keyboard", 1, VISA, "it-forwarded");

        assertThat(paymentService.received()).extracting(Received::requestId).containsExactly("it-forwarded");
        assertThat(logs.from(PaymentServiceStub.LOGGER))
                .isNotEmpty()
                .allSatisfy(line -> assertThat(line.requestId()).as(line.toString()).isEqualTo("it-forwarded"));
    }

    @Test
    @DisplayName("Every request is traced: 10 orders, 10 traces recorded")
    void everyRequestIsTraced() throws Exception {
        for (int i = 0; i < 10; i++) {
            order("user-44", "mouse", 1, VISA, "it-sampled-" + i);
        }

        await().atMost(Duration.ofSeconds(10)).until(() -> serverSpans("user-44").size() >= 10);
        assertThat(serverSpans("user-44")).extracting(SpanData::getTraceId).doesNotHaveDuplicates().hasSize(10);
    }

    @Test
    @DisplayName("The trace of one order: the server span of POST /api/orders has a client span to the payment service as its child")
    void oneTraceTree() throws Exception {
        order("user-45", "keyboard", 1, VISA, "it-trace-tree");

        await().atMost(Duration.ofSeconds(10)).until(() -> serverSpans("user-45").size() == 1);
        SpanData server = serverSpans("user-45").get(0);
        List<SpanData> trace = spans.trace(server.getTraceId());
        Optional<SpanData> client = trace.stream().filter(span -> span.getKind() == SpanKind.CLIENT).findFirst();
        assertThat(client).as("a CLIENT span in trace " + server.getTraceId() + ": " + trace).isPresent();
        assertThat(client.get().getParentSpanId()).as("the client span's parent").isEqualTo(server.getSpanId());
        String sent = paymentService.received().get(0).traceparent();
        assertThat(sent).as("the traceparent the payment service got names the client span as its parent")
                .isEqualTo("00-" + server.getTraceId() + "-" + client.get().getSpanId() + "-01");
    }

    @Test
    @DisplayName("The confirmation email (@Async) is a span in the trace of its request, not the root of a new trace")
    void asyncWorkStaysInTheTrace() throws Exception {
        order("user-46", "keyboard", 1, VISA, "it-async-span");
        waitUntilIdle();

        await().atMost(Duration.ofSeconds(10)).until(() -> serverSpans("user-46").size() == 1 && emailSpan().isPresent());
        SpanData server = serverSpans("user-46").get(0);
        SpanData email = emailSpan().orElseThrow();
        assertThat(email.getTraceId()).as("trace id of the email span").isEqualTo(server.getTraceId());
        assertThat(email.getParentSpanId()).as("parent of the email span").isEqualTo(server.getSpanId());
    }

    /**
     * The server spans of POST /api/orders for one user. By user, because the server span of the
     * previous test's last request can end just after this test started.
     */
    private List<SpanData> serverSpans(String userId) {
        return spans.spans().stream()
                .filter(span -> span.getKind() == SpanKind.SERVER && span.getName().contains("/api/orders"))
                .filter(span -> userId.equals(span.getAttributes().get(AttributeKey.stringKey("user.id"))))
                .toList();
    }

    private Optional<SpanData> emailSpan() {
        return spans.spans().stream().filter(span -> span.getName().contains("confirmation-email")).findFirst();
    }

    private static Set<String> traceIds(List<Line> lines) {
        return lines.stream().map(line -> line.traceId() == null ? "(none)" : line.traceId()).collect(Collectors.toSet());
    }
}
