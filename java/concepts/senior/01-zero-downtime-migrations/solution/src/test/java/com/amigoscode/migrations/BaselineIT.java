package com.amigoscode.migrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.migrations.deploy.Pod;
import com.amigoscode.migrations.deploy.Rollout;
import com.amigoscode.migrations.release.Plan;
import com.amigoscode.migrations.support.PostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** v1 works on its own. Passes from the start and must stay green. */
@Tag("baseline")
class BaselineIT extends PostgresTest {

    @BeforeEach
    void emptyDatabase() {
        resetDatabase();
    }

    @Test
    @DisplayName("v1 starts on an empty database, Flyway applies V1, and v1 creates and reads a customer over HTTP")
    void v1CreatesAndReadsACustomer() throws Exception {
        try (Pod v1 = Pod.start(Plan.EXPAND_CONTRACT.release(1), DB)) {
            Pod.Response created = v1.create("Ada Lovelace", "ada@example.com");
            assertThat(created.status()).as("POST /customers").isEqualTo(201);

            Pod.Response read = v1.get(created.id());
            assertThat(read.status()).as("GET /customers/" + created.id()).isEqualTo(200);
            assertThat(read.name()).as("name read back").isEqualTo("Ada Lovelace");
        }
        assertThat(Rollout.appliedMigrations(DB)).as("Flyway history").containsExactly("V1 create customer");
    }

    @Test
    @DisplayName("v1 answers 404 for a customer that does not exist, not 500")
    void unknownCustomerIsA404() {
        try (Pod v1 = Pod.start(Plan.EXPAND_CONTRACT.release(1), DB)) {
            assertThat(v1.get(999_999).status()).as("GET /customers/999999").isEqualTo(404);
        }
    }
}
