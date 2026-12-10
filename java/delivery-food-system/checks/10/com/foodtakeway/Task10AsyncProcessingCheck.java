package com.foodtakeway;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Task 10: Decouple Order Processing. POST /order answers at once; the 10-second processing
 * happens in the background, and the order goes from unprocessed to PROCESSED.
 *
 * Run with: ./mvnw test -Dcheck=10
 */
class Task10AsyncProcessingCheck extends CheckApplication {

    @Test
    void placingAnOrderReturnsInUnderOneSecond() {
        placeOrder("task10-warmup@example.com", "20.0"); // first call pays for connections and topic set-up

        long start = System.nanoTime();
        HttpResponse<String> response = placeOrder("task10@example.com", "30.0");
        Duration took = Duration.ofNanos(System.nanoTime() - start);

        assertThat(response.statusCode()).isBetween(200, 299);
        assertThat(took).as("POST /order took %s ms", took.toMillis()).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void orderStartsUnprocessedThenIsProcessedInTheBackground() {
        HttpResponse<String> placed = placeOrder("task10@example.com", "150.0");
        String orderId = orderIdOf(placed);
        assertThat(isProcessed(json(placed))).as("status in the POST response: %s", placed.body()).isFalse();

        HttpResponse<String> rightAfter = get("/order/" + orderId);
        assertThat(rightAfter.statusCode()).isEqualTo(200);
        assertThat(isProcessed(json(rightAfter))).as("status right after placing: %s", rightAfter.body()).isFalse();

        JsonNode processed = awaitProcessed(orderId);
        assertThat(processed.path("amount").asDouble()).as("the discount still applies").isCloseTo(135.0, within(0.001));
    }
}
