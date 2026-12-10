package com.amigoscode.ledgerhttp;

import com.amigoscode.ledger.AccountNotFoundException;
import com.amigoscode.ledger.InsufficientFundsException;
import com.amigoscode.ledger.Ledger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/**
 * Task 2: Transfers Endpoint. Run with: ./mvnw test -Dcheck=2
 *
 * <p>Most checks run your app against a mocked Ledger; the last two use a real Ledger.
 */
@ExtendWith(MockitoExtension.class)
class Task2TransfersEndpointCheck {

    @Mock Ledger ledger;
    CheckServer server;

    @AfterEach
    void stop() {
        if (server != null) server.close();
    }

    @Test
    void transferPassesArgumentsThrough() throws Exception {
        server = CheckServer.start(ledger);

        HttpResponse<String> res = server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}");

        assertThat(res.statusCode()).isEqualTo(200);
        verify(ledger).transfer("A", "B", new BigDecimal("30.00"));
    }

    @Test
    void transferToUnknownAccountIs404() throws Exception {
        server = CheckServer.start(ledger);
        AccountNotFoundException notFound = new AccountNotFoundException("Z");
        doThrow(notFound).when(ledger).transfer(eq("A"), eq("Z"), any());

        HttpResponse<String> res = server.post("/transfers", "{\"from\":\"A\",\"to\":\"Z\",\"amount\":\"1\"}");

        assertThat(res.statusCode()).isEqualTo(404);
        assertThat(res.body()).contains(notFound.getMessage());   // the ledger's message, passed on
    }

    @Test
    void insufficientFundsIs422() throws Exception {
        server = CheckServer.start(ledger);
        InsufficientFundsException tooLittle = new InsufficientFundsException("A");
        doThrow(tooLittle).when(ledger).transfer(eq("A"), eq("B"), any());

        HttpResponse<String> res = server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"999\"}");

        assertThat(res.statusCode()).isEqualTo(422);
        assertThat(res.body()).contains(tooLittle.getMessage());
    }

    @Test
    void badAmountIs400() throws Exception {
        server = CheckServer.start(ledger);
        assertThat(server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"lots\"}").statusCode()).isEqualTo(400);
        assertThat(server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\"}").statusCode()).isEqualTo(400);
    }

    @Test
    void ledgerRulesAreNotDuplicatedInTheHandler() throws Exception {
        server = CheckServer.start(ledger);
        // A negative amount reaches the ledger, which is where the rule lives; the handler only maps its answer.
        doThrow(new IllegalArgumentException("amount must be positive")).when(ledger).transfer(eq("A"), eq("B"), eq(new BigDecimal("-1")));

        assertThat(server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"-1\"}").statusCode()).isEqualTo(400);
    }

    @Test
    void openTransferAndRead() throws Exception {
        server = CheckServer.start(new Ledger());
        assertThat(server.post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}").statusCode()).isEqualTo(201);
        assertThat(server.post("/accounts", "{\"id\":\"B\",\"openingBalance\":\"0\"}").statusCode()).isEqualTo(201);
        assertThat(server.post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}").statusCode()).isEqualTo(200);

        assertThat(server.get("/accounts/A").body()).contains("\"balance\":\"70.00\"");
        assertThat(server.get("/accounts/B").body()).contains("\"balance\":\"30.00\"");
    }

    @Test
    void aMissingAccountIdIs400NotA500() throws Exception {
        server = CheckServer.start(new Ledger());
        server.post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}");

        assertThat(server.post("/transfers", "{\"to\":\"A\",\"amount\":\"1\"}").statusCode()).isEqualTo(400);
        assertThat(server.post("/transfers", "{\"from\":\"A\",\"amount\":\"1\"}", "req-11").statusCode()).isEqualTo(400);
    }
}
