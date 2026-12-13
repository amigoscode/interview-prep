package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.observability.orders.OrderService;
import com.amigoscode.observability.payment.PaymentClient;
import com.amigoscode.observability.support.IntegrationTest;
import com.amigoscode.observability.support.LogCapture.Line;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 2, in the running application: the lines written on the request thread. */
@Tag("task2")
class CorrelationIdIT extends IntegrationTest {

    @Test
    @DisplayName("Every line the order service writes on the request thread carries the request's id")
    void requestThreadLinesCarryTheId() throws Exception {
        HttpResponse<String> response = order("user-21", "keyboard", 1, VISA, "it-request-thread");

        List<Line> lines = requestThreadLines();
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(lines).as("lines from OrderService and PaymentClient").hasSizeGreaterThanOrEqualTo(3);
        assertThat(lines).allSatisfy(line -> assertThat(line.requestId()).as(line.toString()).isEqualTo("it-request-thread"));
    }

    @Test
    @DisplayName("The id is in the log line the console prints, not only in the MDC (the log pattern shows it)")
    void theConsoleShowsTheId() throws Exception {
        order("user-22", "keyboard", 1, VISA, "it-in-the-pattern");

        List<Line> lines = requestThreadLines();
        assertThat(lines).isNotEmpty();
        assertThat(lines).allSatisfy(line -> assertThat(line.text()).as("the console line").contains("it-in-the-pattern"));
    }

    private List<Line> requestThreadLines() {
        return logs.lines(line -> (line.logger().equals(OrderService.class.getName())
                || line.logger().equals(PaymentClient.class.getName())) && line.thread().startsWith("http-nio"));
    }
}
