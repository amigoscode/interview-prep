package com.amigoscode.migrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.migrations.deploy.Rollout;
import com.amigoscode.migrations.release.Plan;
import com.amigoscode.migrations.support.PostgresTest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Task 2. The rename as four deploys, v1 to v5. The whole rollout runs once, exactly like
 * ./demo --scenario expand-contract, then each check looks at one deploy window or at the end state.
 */
@Tag("task2")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExpandContractIT extends PostgresTest {

    private static final int REQUESTS = 30;
    private static final int EXTRA_ROWS = 2000;

    private Rollout.Report report;

    @BeforeAll
    void deployEveryRelease() {
        resetDatabase();
        report = Rollout.run(Plan.EXPAND_CONTRACT, DB, REQUESTS, EXTRA_ROWS, line -> {
        });
    }

    @Test
    @DisplayName("Deploy 1, V2 adds full_name: v1 and v2 serve side by side with 0 errors and read each other's customers")
    void deploy1() {
        windowHasNoErrors(1);
    }

    @Test
    @DisplayName("Deploy 2, V3 backfills full_name: v2 and v3 serve side by side with 0 errors, and v3 reads the names of customers v1 created")
    void deploy2() {
        windowHasNoErrors(2);
    }

    @Test
    @DisplayName("Deploy 3, V4 makes name nullable: v3 and v4 serve side by side with 0 errors while v4 stops writing name")
    void deploy3() {
        windowHasNoErrors(3);
    }

    @Test
    @DisplayName("Deploy 4, V5 drops name: v4 and v5 serve side by side with 0 errors")
    void deploy4() {
        windowHasNoErrors(4);
    }

    @Test
    @DisplayName("Flyway history: V1 to V5 applied in order, five separate successful migrations")
    void historyHasFiveSeparateMigrations() throws Exception {
        assertThat(count("select count(*) from flyway_schema_history where not success")).as("failed migrations").isZero();
        assertThat(text("select string_agg(version, ',' order by installed_rank) from flyway_schema_history"))
                .as("versions in the order they were applied")
                .isEqualTo("1,2,3,4,5");
    }

    @Test
    @DisplayName("After the last deploy: customer has full_name and no name column, and every customer still has a full name")
    void endState() throws Exception {
        assertThat(customerColumns()).as("columns of customer").contains("full_name").doesNotContain("name");
        assertThat(count("select count(*) from customer where full_name is null")).as("customers without a full name").isZero();
        assertThat(count("select count(*) from customer")).as("customers").isGreaterThan(EXTRA_ROWS);
        assertThat(text("select full_name from customer where email = 'ada@example.com'")).as("customer created by v1").isEqualTo("Ada Lovelace");
    }

    private void windowHasNoErrors(int number) {
        assertThat(report.failure()).as("before the first deploy").isNull();
        Rollout.Deploy deploy = report.deploy(number).orElse(null);
        assertThat(deploy).as("deploy " + number + " never ran: an earlier deploy failed").isNotNull();
        assertThat(deploy.failure()).as("deploy " + number + " (" + deploy.from() + " -> " + deploy.to() + ")").isNull();
        assertThat(deploy.old().errors()).as(deploy.from() + " requests that failed, of " + REQUESTS + ". First: " + deploy.old().firstErrors()).isZero();
        assertThat(deploy.fresh().errors()).as(deploy.to() + " requests that failed, of " + REQUESTS + ". First: " + deploy.fresh().firstErrors()).isZero();
    }
}
