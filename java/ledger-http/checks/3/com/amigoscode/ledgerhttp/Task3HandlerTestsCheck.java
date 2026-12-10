package com.amigoscode.ledgerhttp;

import com.amigoscode.ledger.Ledger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Task 3: Handler Tests With Mockito. Run with: ./mvnw test -Dcheck=3
 *
 * <p>This task is about your own tests, which no check can grade. What it can check is the rule
 * your tests must prove: a malformed body is 400 and never reaches the ledger.
 */
@ExtendWith(MockitoExtension.class)
class Task3HandlerTestsCheck {

    @Mock Ledger ledger;
    CheckServer server;

    @AfterEach
    void stop() {
        if (server != null) server.close();
    }

    @Test
    void malformedBodyIs400AndNeverReachesTheLedger() throws Exception {
        server = CheckServer.start(ledger);
        assertThat(server.post("/transfers", "not json").statusCode()).isEqualTo(400);
        assertThat(server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":{}}").statusCode()).isEqualTo(400);
        assertThat(server.post("/accounts", "").statusCode()).isEqualTo(400);
        verifyNoInteractions(ledger);
    }
}
