package com.amigoscode.ledgerhttp;

import com.amigoscode.ledger.Ledger;
import com.amigoscode.ledger.TransferReceipt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 4: Idempotent Transfers Over HTTP. Run with: ./mvnw test -Dcheck=4
 *
 * <p>The first three checks run your app against a mocked Ledger; the rest use a real Ledger.
 */
@ExtendWith(MockitoExtension.class)
class Task4IdempotentTransfersCheck {

    @Mock Ledger ledger;
    CheckServer server;

    @AfterEach
    void stop() {
        if (server != null) server.close();
    }

    @Test
    void idempotencyKeyGoesToTheKeyedTransfer() throws Exception {
        server = CheckServer.start(ledger);
        when(ledger.transfer("req-1", "A", "B", new BigDecimal("30.00"))).thenReturn(new TransferReceipt("req-1", true, null));

        HttpResponse<String> res = server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}", "req-1");

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"idempotencyKey\":\"req-1\"");
    }

    @Test
    void aRememberedFailureIs422WithItsReason() throws Exception {
        server = CheckServer.start(ledger);
        when(ledger.transfer("req-2", "A", "B", new BigDecimal("999")))
            .thenReturn(new TransferReceipt("req-2", false, "insufficient funds in A"));

        HttpResponse<String> res = server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"999\"}", "req-2");

        assertThat(res.statusCode()).isEqualTo(422);
        assertThat(res.body()).contains("insufficient funds in A");
    }

    @Test
    void aBlankKeyMeansNoKey() throws Exception {
        server = CheckServer.start(ledger);
        assertThat(server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}", " ").statusCode()).isEqualTo(200);
        verify(ledger).transfer("A", "B", new BigDecimal("30.00"));
    }

    @Test
    void idempotencyKeyStopsARetriedTransferFromMovingMoneyTwice() throws Exception {
        server = CheckServer.start(new Ledger());
        server.post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}");
        server.post("/accounts", "{\"id\":\"B\",\"openingBalance\":\"0\"}");

        String body = "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}";
        assertThat(server.post("/transfers", body, "req-42").statusCode()).isEqualTo(200);
        assertThat(server.post("/transfers", body, "req-42").statusCode()).isEqualTo(200); // the client retried
        assertThat(server.post("/transfers", body, "req-42").statusCode()).isEqualTo(200);

        assertThat(server.get("/accounts/A").body()).contains("\"balance\":\"70.00\"");
        assertThat(server.get("/accounts/B").body()).contains("\"balance\":\"30.00\"");
    }

    @Test
    void aFailedKeyedTransferReplaysItsFailure() throws Exception {
        server = CheckServer.start(new Ledger());
        server.post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"10.00\"}");
        server.post("/accounts", "{\"id\":\"B\",\"openingBalance\":\"0\"}");

        String body = "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}";
        assertThat(server.post("/transfers", body, "req-7").statusCode()).isEqualTo(422);
        // A now has 60.00, enough for the transfer, so only the remembered answer can still say 422.
        server.post("/accounts", "{\"id\":\"C\",\"openingBalance\":\"50.00\"}");
        assertThat(server.post("/transfers", "{\"from\":\"C\",\"to\":\"A\",\"amount\":\"50.00\"}").statusCode()).isEqualTo(200);
        assertThat(server.post("/transfers", body, "req-7").statusCode()).isEqualTo(422); // still the first answer

        assertThat(server.get("/accounts/A").body()).contains("\"balance\":\"60.00\"");
        assertThat(server.get("/accounts/B").body()).contains("\"balance\":\"0\"");
    }

    @Test
    void aKeyedTransferKeepsTheStatusCodesAndRemembersOnlyRealAttempts() throws Exception {
        server = CheckServer.start(new Ledger());
        server.post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}");

        String body = "{\"from\":\"A\",\"to\":\"Z\",\"amount\":\"30.00\"}";
        assertThat(server.post("/transfers", body, "req-9").statusCode()).isEqualTo(404); // same as without a key
        assertThat(server.post("/transfers", "{\"from\":\"A\",\"to\":\"Z\",\"amount\":\"-1\"}", "req-10").statusCode()).isEqualTo(400);

        // Nothing was attempted, so nothing was remembered: once Z exists, the retry goes through.
        server.post("/accounts", "{\"id\":\"Z\",\"openingBalance\":\"0\"}");
        assertThat(server.post("/transfers", body, "req-9").statusCode()).isEqualTo(200);
        assertThat(server.get("/accounts/Z").body()).contains("\"balance\":\"30.00\"");
    }
}
