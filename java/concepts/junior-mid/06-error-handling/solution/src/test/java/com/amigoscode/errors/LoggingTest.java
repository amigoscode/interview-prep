package com.amigoscode.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.amigoscode.errors.support.Logs;
import com.amigoscode.errors.support.UnitApi;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for what the application writes to its log. GET /api/orders/average-total?status=CANCELLED
 * hits a real bug (0 divided by 0), so it is the one request here that must be a 500.
 */
@Tag("task6")
class LoggingTest {

    private static final String BUG = "/api/orders/average-total?status=CANCELLED";

    private final UnitApi api = new UnitApi();

    @Test
    @DisplayName("Logging (unit): a 500 is logged once, at ERROR, with the method, the path and the stack trace")
    void serverErrorIsLoggedOnceWithTheRequest() throws Exception {
        try (Logs logs = Logs.capture()) {
            api.get(BUG).andExpect(status().isInternalServerError());

            assertThat(logs.errors()).as("ERROR entries: " + logs.describe()).hasSize(1);
            ILoggingEvent error = logs.errors().get(0);
            assertThat(error.getFormattedMessage()).as("the ERROR message").contains("GET").contains("/api/orders/average-total");
            assertThat(error.getThrowableProxy()).as("the stack trace of the ERROR").isNotNull();
        }
    }

    @Test
    @DisplayName("Logging (unit): the 500 body has an errorId, and the ERROR in the log has the same id")
    void serverErrorHasAnIdInTheBodyAndTheLog() throws Exception {
        try (Logs logs = Logs.capture()) {
            String body = api.get(BUG).andExpect(status().isInternalServerError())
                    .andReturn().getResponse().getContentAsString();

            String errorId = body.contains("\"errorId\"") ? JsonPath.read(body, "$.errorId") : null;
            assertThat(errorId).as("errorId in the body " + body).isNotBlank();
            assertThat(logs.errors()).as("ERROR entries: " + logs.describe()).isNotEmpty();
            assertThat(logs.errors().get(0).getFormattedMessage()).as("the ERROR message").contains(errorId);
        }
    }

    @Test
    @DisplayName("Logging (unit): a 404, a 400 and a 409 write nothing at ERROR and no stack trace")
    void clientMistakesAreNotLoggedAsErrors() throws Exception {
        try (Logs logs = Logs.capture()) {
            api.get("/api/orders/999").andExpect(status().isNotFound());
            api.post("/api/orders", UnitApi.VALID_ORDER.replace("Nina Patel", " ")).andExpect(status().isBadRequest());
            api.post("/api/orders", "{\"customer\": ").andExpect(status().isBadRequest());
            api.post("/api/orders/3/cancel").andExpect(status().isConflict());

            assertThat(logs.errors()).as("ERROR entries: " + logs.describe()).isEmpty();
            assertThat(logs.all()).as("entries with a stack trace: " + logs.describe())
                    .noneMatch(event -> event.getThrowableProxy() != null);
        }
    }
}
