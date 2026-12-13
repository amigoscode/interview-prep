package com.amigoscode.authz;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.authz.support.Api.Response;
import com.amigoscode.authz.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Object-level authorisation: "is this invoice yours?". alice works for merchant-a (invoices 1 to
 * 3), bob for merchant-b (invoices 4 to 6). Both have perfectly valid tokens.
 */
@Tag("task2")
class ObjectLevelAuthorisationIT extends IntegrationTest {

    @Test
    @DisplayName("IDOR: alice reads her own invoice 1: 200")
    void ownInvoiceIsReadable() {
        Response response = api.get("/invoices/1", tokenFor("alice"));

        assertThat(response.status()).as("status").isEqualTo(200);
        assertThat(response.json().path("number").asString()).as("number").isEqualTo("A-1001");
    }

    @Test
    @DisplayName("IDOR: alice asks for invoice 4 of merchant-b (and bob for invoice 1 of merchant-a): 404, and none of its data in the body")
    void anotherMerchantsInvoiceIsNotFound() {
        Response alice = api.get("/invoices/4", tokenFor("alice"));
        Response bob = api.get("/invoices/1", tokenFor("bob"));

        assertThat(alice.status()).as("status of alice -> invoice 4").isEqualTo(404);
        assertThat(alice.body()).as("body").doesNotContain("B-2001").doesNotContain("Riverside Gym");
        assertThat(bob.status()).as("status of bob -> invoice 1").isEqualTo(404);
        assertThat(bob.body()).as("body").doesNotContain("A-1001").doesNotContain("Hill Road Florist");
    }

    @Test
    @DisplayName("IDOR: alice updates invoice 5 of merchant-b: 404, and the invoice is unchanged in the database")
    void anotherMerchantsInvoiceCannotBeChanged() {
        Response response = api.put("/invoices/5", tokenFor("alice"), "{\"customer\":\"Changed by alice\",\"amountCents\":1}");

        assertThat(response.status()).as("status").isEqualTo(404);
        assertThat(amountOf(5)).as("amount of invoice 5 in the database").isEqualTo(4500);
    }

    @Test
    @DisplayName("IDOR: alice deletes invoice 6 of merchant-b: 404, and the invoice is still there")
    void anotherMerchantsInvoiceCannotBeDeleted() {
        Response response = api.delete("/invoices/6", tokenFor("alice"));

        assertThat(response.status()).as("status").isEqualTo(404);
        assertThat(merchantOf(6)).as("invoice 6 in the database").isEqualTo("merchant-b");
    }

    @Test
    @DisplayName("IDOR: another merchant's invoice and an id that does not exist get exactly the same 404, so ids cannot be probed")
    void anotherMerchantsInvoiceLooksLikeAnIdThatDoesNotExist() {
        String alice = tokenFor("alice");

        Response someoneElses = api.get("/invoices/4", alice);
        Response missing = api.get("/invoices/999", alice);

        assertThat(someoneElses.status()).as("status for invoice 4 (exists, merchant-b)").isEqualTo(404);
        assertThat(missing.status()).as("status for invoice 999 (does not exist)").isEqualTo(404);
        assertThat(someoneElses.body().replace("/4", "/N").replace(" 4 ", " N "))
                .as("the two bodies, with the id taken out")
                .isEqualTo(missing.body().replace("/999", "/N").replace(" 999 ", " N "));
    }

    @Test
    @DisplayName("IDOR: alice can still update and delete her own invoices: 200 and 204")
    void ownInvoicesCanStillBeChangedAndDeleted() {
        String alice = tokenFor("alice");

        Response updated = api.put("/invoices/2", alice, "{\"customer\":\"Garden Cafe Ltd\",\"amountCents\":8000}");
        Response deleted = api.delete("/invoices/3", alice);

        assertThat(updated.status()).as("PUT /invoices/2").isEqualTo(200);
        assertThat(amountOf(2)).as("amount of invoice 2 in the database").isEqualTo(8000);
        assertThat(deleted.status()).as("DELETE /invoices/3").isEqualTo(204);
        assertThat(merchantOf(3)).as("invoice 3 in the database").isNull();
    }
}
