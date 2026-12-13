package com.amigoscode.pool;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.pool.support.IntegrationTest;
import com.amigoscode.pool.support.Requests;
import com.amigoscode.pool.support.Requests.Reply;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 1. The original checkout, one @Transactional method around the payment call, kept on purpose
 * (?flow=one-transaction). The provider holds every payment at a gate, so the test decides when it
 * answers. These tests document the problem: they pass from the start and stay green.
 */
@Tag("task1")
class SeeItBreakIT extends IntegrationTest {

    private static final String ONE_TRANSACTION = "/api/carts/%d/checkout?flow=one-transaction";

    /** Starts 10 checkouts and waits until every one of them is at the provider (or has failed). */
    private Requests tenCheckoutsWaitingOnTheProvider() {
        provider.hang();
        Requests checkouts = Requests.start(port, 10, "POST", i -> ONE_TRANSACTION.formatted(i));
        waitUntil(() -> provider.payments().inProgress() + checkouts.answered() == 10);
        return checkouts;
    }

    @Test
    @DisplayName("One transaction around the payment call: 10 checkouts waiting on the provider hold all 10 connections (active 10, idle 0)")
    void tenCheckoutsHoldTheWholePool() {
        Requests checkouts = tenCheckoutsWaitingOnTheProvider();
        int active;
        int idle;
        try {
            active = pool().getActiveConnections();
            idle = pool().getIdleConnections();
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(active).as("active connections").isEqualTo(10);
        assertThat(idle).as("idle connections").isZero();
    }

    @Test
    @DisplayName("Postgres sees those 10 sessions as 'idle in transaction': nothing to do, but a transaction open")
    void postgresSeesIdleInTransaction() {
        Requests checkouts = tenCheckoutsWaitingOnTheProvider();
        List<String> states;
        try {
            states = sessionStates();
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(states).as("state of each checkout-service session in pg_stat_activity")
                .filteredOn("idle in transaction"::equals).hasSize(10);
    }

    @Test
    @DisplayName("The 11th checkout waits for a connection (threadsAwaitingConnection > 0), then fails with SQLTransientConnectionException: 503 DB_POOL_TIMEOUT")
    void theEleventhCheckoutTimesOut() {
        Requests checkouts = tenCheckoutsWaitingOnTheProvider();
        Requests eleventh;
        AtomicInteger mostWaiting = new AtomicInteger();
        List<Reply> replies;
        try {
            eleventh = Requests.start(port, 1, "POST", i -> ONE_TRANSACTION.formatted(11));
            waitUntil(() -> {
                mostWaiting.accumulateAndGet(pool().getThreadsAwaitingConnection(), Math::max);
                return eleventh.answered() == 1;
            });
            replies = eleventh.finish();
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(mostWaiting.get()).as("most threads seen waiting for a connection").isPositive();
        assertThat(replies.getFirst().status()).as(replies.getFirst().body()).isEqualTo(503);
        assertThat(replies.getFirst().body()).contains("DB_POOL_TIMEOUT", "Connection is not available, request timed out after");
    }

    @Test
    @DisplayName("/api/products, which has nothing to do with checkout, fails the same way: 20 of 20 get 503 DB_POOL_TIMEOUT")
    void unrelatedEndpointFails() {
        Requests checkouts = tenCheckoutsWaitingOnTheProvider();
        List<Reply> products;
        try {
            products = Requests.start(port, 20, "GET", i -> "/api/products").finish();
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(Requests.count(products, 503)).as("product list requests that got 503").isEqualTo(20);
        assertThat(products.getFirst().body()).contains("DB_POOL_TIMEOUT");
    }

    @Test
    @DisplayName("/actuator/health answers 503 DOWN, because its database check cannot get a connection either")
    void healthGoesDown() {
        Requests checkouts = tenCheckoutsWaitingOnTheProvider();
        Reply health;
        try {
            health = Requests.get(port, "/actuator/health");
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(health.status()).as(health.body()).isEqualTo(503);
        assertThat(Requests.field(health.body(), "/status")).as(health.body()).isEqualTo("DOWN");
        assertThat(Requests.field(health.body(), "/components/db/status")).as("the db check in " + health.body()).isEqualTo("DOWN");
    }

    @Test
    @DisplayName("When the provider answers, all 10 checkouts are PAID and every connection goes back to the pool")
    void everythingRecoversWhenTheProviderAnswers() {
        Requests checkouts = tenCheckoutsWaitingOnTheProvider();
        provider.releaseAll();
        List<Reply> replies = checkouts.finish();
        waitUntil(() -> pool().getActiveConnections() == 0);

        assertThat(Requests.unexpected(replies, 201)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from orders where status = 'PAID'", Integer.class)).isEqualTo(10);
    }
}
