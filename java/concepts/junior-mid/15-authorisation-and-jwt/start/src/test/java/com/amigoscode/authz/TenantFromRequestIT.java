package com.amigoscode.authz;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.authz.support.Api.Response;
import com.amigoscode.authz.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The merchant comes from the token, never from the request. Not from a query parameter, not from
 * the JSON body, and the body cannot set the id or the status either (mass assignment).
 */
@Tag("task4")
class TenantFromRequestIT extends IntegrationTest {

    private static final String NEW_INVOICE = "\"number\":\"A-1004\",\"customer\":\"Corner Shop\",\"amountCents\":2500";

    @Test
    @DisplayName("Tenant: GET /invoices as alice returns her 3 invoices, all of merchant-a")
    void listReturnsOwnInvoices() {
        Response response = api.get("/invoices", tokenFor("alice"));

        assertThat(response.status()).as("status").isEqualTo(200);
        assertThat(merchants(response.json())).as("merchant of every invoice returned")
                .containsExactly("merchant-a", "merchant-a", "merchant-a");
    }

    @Test
    @DisplayName("Tenant: GET /invoices?merchantId=merchant-b as alice still returns only merchant-a's invoices")
    void merchantIdParameterIsIgnored() {
        Response response = api.get("/invoices?merchantId=merchant-b", tokenFor("alice"));

        assertThat(response.status()).as("status").isEqualTo(200);
        assertThat(merchants(response.json())).as("merchant of every invoice returned")
                .containsExactly("merchant-a", "merchant-a", "merchant-a");
    }

    @Test
    @DisplayName("Tenant: POST /invoices with merchantId merchant-b in the body creates the invoice for alice's own merchant-a")
    void merchantIdInTheBodyIsIgnored() {
        Response response = api.post("/invoices", tokenFor("alice"), "{" + NEW_INVOICE + ",\"merchantId\":\"merchant-b\"}");

        assertThat(response.status()).as("status").isEqualTo(201);
        assertThat(response.json().path("merchantId").asString()).as("merchantId in the response").isEqualTo("merchant-a");
        assertThat(invoicesOf("merchant-a")).as("invoices of merchant-a in the database").isEqualTo(4);
        assertThat(invoicesOf("merchant-b")).as("invoices of merchant-b in the database").isEqualTo(3);
    }

    @Test
    @DisplayName("Mass assignment: POST /invoices with \"id\":4 in the body creates a new invoice and leaves invoice 4 of merchant-b alone")
    void idInTheBodyIsIgnored() {
        Response response = api.post("/invoices", tokenFor("alice"), "{\"id\":4," + NEW_INVOICE + "}");

        assertThat(response.status()).as("status").isEqualTo(201);
        assertThat(response.json().path("id").asLong()).as("id of the new invoice").isEqualTo(7);
        assertThat(merchantOf(4)).as("merchant of invoice 4 in the database").isEqualTo("merchant-b");
        assertThat(amountOf(4)).as("amount of invoice 4 in the database").isEqualTo(99000);
    }

    @Test
    @DisplayName("Mass assignment: POST /invoices with \"status\":\"PAID\" in the body still creates a DRAFT")
    void statusInTheBodyIsIgnored() {
        Response response = api.post("/invoices", tokenFor("alice"), "{" + NEW_INVOICE + ",\"status\":\"PAID\"}");

        assertThat(response.status()).as("status").isEqualTo(201);
        assertThat(response.json().path("status").asString()).as("status of the new invoice").isEqualTo("DRAFT");
    }

    @Test
    @DisplayName("Validation: POST /invoices without a customer, or with a negative amount, is a 400 (not a 500)")
    void invalidInvoiceIsABadRequest() {
        String alice = tokenFor("alice");

        Response noCustomer = api.post("/invoices", alice, "{\"number\":\"A-1005\",\"amountCents\":2500}");
        Response negative = api.post("/invoices", alice, "{\"number\":\"A-1005\",\"customer\":\"Corner Shop\",\"amountCents\":-5}");

        assertThat(noCustomer.status()).as("status without a customer").isEqualTo(400);
        assertThat(negative.status()).as("status with a negative amount").isEqualTo(400);
        assertThat(invoicesOf("merchant-a")).as("invoices of merchant-a in the database").isEqualTo(3);
    }

    private static List<String> merchants(JsonNode invoices) {
        List<String> merchants = new ArrayList<>();
        for (JsonNode invoice : invoices) {
            merchants.add(invoice.path("merchantId").asString());
        }
        return merchants;
    }
}
