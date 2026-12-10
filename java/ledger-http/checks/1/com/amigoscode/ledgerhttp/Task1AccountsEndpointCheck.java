package com.amigoscode.ledgerhttp;

import com.amigoscode.ledger.AccountNotFoundException;
import com.amigoscode.ledger.Ledger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 1: Accounts Endpoint. Run with: ./mvnw test -Dcheck=1
 *
 * <p>Most checks run your app against a mocked Ledger; the last one uses a real Ledger.
 */
@ExtendWith(MockitoExtension.class)
class Task1AccountsEndpointCheck {

    @Mock Ledger ledger;
    CheckServer server;

    @AfterEach
    void stop() {
        if (server != null) server.close();
    }

    @Test
    void getAccountReturnsBalanceFromLedger() throws Exception {
        server = CheckServer.start(ledger);
        when(ledger.balance("A")).thenReturn(new BigDecimal("100.00"));

        HttpResponse<String> res = server.get("/accounts/A");

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"id\":\"A\"").contains("\"balance\":\"100.00\"");
    }

    @Test
    void moneyIsAPlainStringNeverScientificNotation() throws Exception {
        server = CheckServer.start(ledger);
        when(ledger.balance("A")).thenReturn(new BigDecimal("1E+3"));

        assertThat(server.get("/accounts/A").body()).contains("\"balance\":\"1000\"");
    }

    @Test
    void unknownAccountIs404() throws Exception {
        server = CheckServer.start(ledger);
        when(ledger.balance("nope")).thenThrow(new AccountNotFoundException("nope"));

        assertThat(server.get("/accounts/nope").statusCode()).isEqualTo(404);
    }

    @Test
    void openAccountCallsLedgerAndReturns201() throws Exception {
        server = CheckServer.start(ledger);
        // Only needed if your handler reads the balance back for the response body.
        lenient().when(ledger.balance("A")).thenReturn(new BigDecimal("100.00"));

        HttpResponse<String> res = server.post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}");

        assertThat(res.statusCode()).isEqualTo(201);
        verify(ledger).open("A", new BigDecimal("100.00"));
    }

    @Test
    void duplicateAccountIs400AndUnknownIs404() throws Exception {
        server = CheckServer.start(new Ledger());
        server.post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"1\"}");
        assertThat(server.post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"1\"}").statusCode()).isEqualTo(400);
        assertThat(server.get("/accounts/Z").statusCode()).isEqualTo(404);
    }
}
