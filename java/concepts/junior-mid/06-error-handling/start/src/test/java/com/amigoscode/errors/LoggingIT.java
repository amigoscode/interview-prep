package com.amigoscode.errors;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.errors.support.Api;
import com.amigoscode.errors.support.IntegrationTest;
import com.amigoscode.errors.support.Logs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task6")
class LoggingIT extends IntegrationTest {

    @Test
    @DisplayName("Logging: over HTTP, the real bug answers 500 with an errorId, and one ERROR in the log carries that id")
    void realBugCanBeFoundInTheLog() {
        try (Logs logs = Logs.capture()) {
            Api.Reply reply = api.get("/api/orders/average-total?status=CANCELLED");

            assertThat(reply.status()).isEqualTo(500);
            String errorId = reply.json().path("errorId").asString("");
            assertThat(errorId).as("errorId in the body " + reply.body()).isNotBlank();
            assertThat(logs.errors()).as("ERROR entries: " + logs.describe()).hasSize(1);
            assertThat(logs.errors().get(0).getFormattedMessage()).as("the ERROR message")
                    .contains(errorId).contains("/api/orders/average-total");
        }
    }
}
