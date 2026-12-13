package com.amigoscode.errors;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.errors.support.Api;
import com.amigoscode.errors.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task5")
class DuplicateReferenceIT extends IntegrationTest {

    private static final String REUSED = VALID_ORDER.replace("PO-2001", "PO-1001");

    @Test
    @DisplayName("Duplicate: a new order with the reference PO-1001 returns 409 as application/problem+json, naming it")
    void reusedReferenceIsConflict() {
        Api.Reply reply = api.post("/api/orders", REUSED);

        assertThat(reply.status()).isEqualTo(409);
        assertThat(reply.contentType()).isEqualTo("application/problem+json");
        assertThat(reply.json().path("detail").asString("")).as("detail").contains("PO-1001");
        assertThat(orderRows()).as("order rows").isEqualTo(5);
    }

    @Test
    @DisplayName("Duplicate: the 409 shows no SQL, no constraint name and no class name")
    void conflictShowsNoSql() {
        Api.Reply reply = api.post("/api/orders", REUSED);

        assertThat(reply.status()).as("a 4xx").isBetween(400, 499);
        assertThat(reply.body().toLowerCase()).doesNotContain(INTERNALS);
    }

    @Test
    @DisplayName("Duplicate: a new reference is still accepted with 201 (it always was: keep it that way)")
    void newReferenceIsAccepted() {
        Api.Reply reply = api.post("/api/orders", VALID_ORDER);

        assertThat(reply.status()).isEqualTo(201);
        assertThat(orderRows()).as("order rows").isEqualTo(6);
    }
}
