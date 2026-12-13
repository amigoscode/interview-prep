package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.observability.orders.FraudCheck;
import com.amigoscode.observability.orders.NotificationService;
import com.amigoscode.observability.orders.PricingService;
import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.support.IntegrationTest;
import com.amigoscode.observability.support.LogCapture.Line;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/**
 * Task 3. One order runs on four threads of the order service. Each test sends an order with a
 * known X-Request-Id, waits until its confirmation email has gone out, and looks at the lines.
 */
@Tag("task3")
class AsyncContextIT extends IntegrationTest {

    @Test
    @DisplayName("The pricing line (CompletableFuture.supplyAsync on the pricing pool) carries the request id")
    void pricingPool() throws Exception {
        assertEveryLineOf(PricingService.class, "pricing-", "it-pricing");
    }

    @Test
    @DisplayName("The fraud check line (a virtual thread) carries the request id")
    void virtualThread() throws Exception {
        assertEveryLineOf(FraudCheck.class, "fraud-check-", "it-fraud-check");
    }

    @Test
    @DisplayName("The confirmation email lines (@Async) carry the request id")
    void asyncMethod() throws Exception {
        assertEveryLineOf(NotificationService.class, "email-", "it-email");
    }

    @Test
    @DisplayName("A pool thread does not keep a request's id: a task submitted without one runs without one")
    void poolThreadsForget() throws Exception {
        order("user-34", "keyboard", 1, VISA, "it-keep-out");
        waitUntilIdle();
        Executor pricingPool = context.getBean("pricingExecutor", Executor.class);

        // Four tasks that wait for each other: they must run on four different threads, so one of
        // them is the thread that priced the order above.
        CyclicBarrier allFourAtOnce = new CyclicBarrier(4);
        List<CompletableFuture<String>> seen = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            seen.add(CompletableFuture.supplyAsync(() -> {
                try {
                    allFourAtOnce.await(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return Thread.currentThread().getName() + " requestId=" + MDC.get("requestId");
            }, pricingPool));
        }

        assertThat(seen).extracting(CompletableFuture::join)
                .allSatisfy(task -> assertThat(task).endsWith("requestId=null"));
    }

    @Test
    @DisplayName("50 orders at the same moment: every line of the order service carries the id of its own request (7 per confirmed order, 5 for the refused one)")
    void fiftyRequestsFiftyStories() throws Exception {
        List<HttpResponse<String>> responses = atTheSameMoment(50, i -> orderRequest("user-" + (i + 1), "webcam", 1,
                i == 36 ? PaymentServiceStub.EXPIRED_CARD : VISA, String.format("it-burst-%02d", i + 1)));
        waitUntilIdle();

        List<Line> orderService = logs.lines(line -> line.logger().startsWith("com.amigoscode.observability"));
        List<Line> withoutId = orderService.stream().filter(line -> line.requestId() == null).toList();
        assertThat(withoutId).as("%d of %d lines have no request id, for example %s", withoutId.size(),
                orderService.size(), withoutId.isEmpty() ? "" : withoutId.get(0)).isEmpty();

        Map<String, List<Line>> byRequest = orderService.stream().collect(Collectors.groupingBy(Line::requestId));
        Map<String, String> wrong = new HashMap<>();
        for (int i = 0; i < 50; i++) {
            String id = String.format("it-burst-%02d", i + 1);
            String orderId = json(responses.get(i).body(), "orderId");
            int expected = responses.get(i).statusCode() == 201 ? 7 : 5;
            List<Line> lines = byRequest.getOrDefault(id, List.of());
            if (lines.size() != expected || lines.stream().anyMatch(line -> !orderId.equals(line.orderId()))) {
                wrong.put(id, lines.size() + " lines (expected " + expected + "), order ids "
                        + lines.stream().map(Line::orderId).distinct().toList() + " (expected " + orderId + ")");
            }
        }
        assertThat(wrong).as("requests whose lines are wrong").isEmpty();
        assertThat(byRequest.keySet()).as("request ids found in the lines").hasSize(50);
    }

    private void assertEveryLineOf(Class<?> type, String threadPrefix, String requestId) throws Exception {
        HttpResponse<String> response = order("user-3", "monitor", 1, VISA, requestId);
        waitUntilIdle();

        List<Line> lines = logs.from(type);
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(lines).as("lines from " + type.getSimpleName()).isNotEmpty();
        assertThat(lines).allSatisfy(line -> {
            assertThat(line.thread()).as(line.toString()).startsWith(threadPrefix);
            assertThat(line.requestId()).as(line.toString()).isEqualTo(requestId);
        });
    }
}
