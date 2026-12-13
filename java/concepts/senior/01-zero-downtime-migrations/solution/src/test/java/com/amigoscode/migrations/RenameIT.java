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
 * Task 1. These checks pass on purpose: they pin down what the one-step rename does to the running v1.
 * The deploy runs once, then each check looks at one part of the result.
 */
@Tag("task1")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RenameIT extends PostgresTest {

    private static final int REQUESTS = 30;

    private Rollout.Deploy deploy;

    @BeforeAll
    void deployV2() {
        resetDatabase();
        Rollout.Report report = Rollout.run(Plan.RENAME, DB, REQUESTS, 100, line -> {
        });
        deploy = report.deploy(1).orElse(null);
    }

    @Test
    @DisplayName("Rename: once v2's migration has run, every v1 request in the deploy window fails (this documents the bug)")
    void everyV1RequestFails() {
        assertThat(deploy).as("the deploy from v1 to v2").isNotNull();
        assertThat(deploy.failure()).as("v2 starting").isNull();
        assertThat(deploy.old().errors()).as("v1 requests that failed, of " + REQUESTS).isEqualTo(REQUESTS);
        assertThat(deploy.old().firstErrors()).as("v1's errors").allMatch(error -> error.contains("column \"name\""));
    }

    @Test
    @DisplayName("Rename: v2 serves every request in the same window: the new version is fine, the old one is broken")
    void v2IsFine() {
        assertThat(deploy).as("the deploy from v1 to v2").isNotNull();
        assertThat(deploy.fresh().errors()).as("v2 requests that failed. First: " + deploy.fresh().firstErrors()).isZero();
    }
}
