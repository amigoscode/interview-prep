package com.amigoscode.pool;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.pool.checkout.CheckoutResult;
import com.amigoscode.pool.checkout.CheckoutService;
import com.amigoscode.pool.checkout.PaymentPendingException;
import com.amigoscode.pool.checkout.PaymentReconciler;
import com.amigoscode.pool.support.Calls;
import com.amigoscode.pool.support.IntegrationTest;
import com.amigoscode.pool.support.Requests;
import com.amigoscode.pool.support.Requests.Reply;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Task 2. CheckoutService is called directly, from 10 threads, not over HTTP: only the service
 * decides when a connection is taken and given back. The provider holds every payment at a gate.
 */
@Tag("task2")
class SplitCheckoutIT extends IntegrationTest {

    @Autowired
    private CheckoutService checkout;

    @Autowired
    private PaymentReconciler reconciler;

    /** Starts 10 checkouts and waits until every one of them is at the provider (or has failed). */
    private Calls<CheckoutResult> tenCheckoutsWaitingOnTheProvider() {
        provider.hang();
        Calls<CheckoutResult> checkouts = Calls.start(10, i -> () -> checkout.checkout(i));
        waitUntil(() -> provider.payments().inProgress() + checkouts.failed() == 10);
        return checkouts;
    }

    @Test
    @DisplayName("Split checkout: while 10 checkouts wait for the provider, none of them holds a database connection")
    void noConnectionHeldWhileWaiting() {
        Calls<CheckoutResult> checkouts = tenCheckoutsWaitingOnTheProvider();
        String pool;
        int active;
        try {
            pool = poolState();
            active = pool().getActiveConnections();
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(active).as("connections held while 10 checkouts wait for the provider (pool: " + pool + ")").isZero();
    }

    @Test
    @DisplayName("Split checkout: while the provider hangs, 20 product list requests all answer 200")
    void productsKeepAnswering() {
        Calls<CheckoutResult> checkouts = tenCheckoutsWaitingOnTheProvider();
        List<Reply> products;
        try {
            products = Requests.start(port, 20, "GET", i -> "/api/products").finish();
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(Requests.unexpected(products, 200)).isEmpty();
    }

    @Test
    @DisplayName("Split checkout: while the provider hangs, /actuator/health stays UP")
    void healthStaysUp() {
        Calls<CheckoutResult> checkouts = tenCheckoutsWaitingOnTheProvider();
        Reply health;
        try {
            health = Requests.get(port, "/actuator/health");
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(health.status()).as(health.body()).isEqualTo(200);
    }

    @Test
    @DisplayName("Split checkout: before the provider is called, each order is saved as PAYMENT_PENDING, and the provider receives that order's idempotency key")
    void ordersArePendingWhileWaiting() {
        Calls<CheckoutResult> checkouts = tenCheckoutsWaitingOnTheProvider();
        List<String> statuses;
        List<String> keysSaved;
        List<String> keysSent;
        try {
            statuses = queryOutsideThePool("select status from orders");
            keysSaved = queryOutsideThePool("select idempotency_key::text from orders");
            keysSent = provider.keysReceived();
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(statuses).as("orders saved (and committed) while the provider hangs").hasSize(10).containsOnly("PAYMENT_PENDING");
        assertThat(keysSent).as("Idempotency-Key of each payment call").containsExactlyInAnyOrderElementsOf(keysSaved);
        assertThat(jdbc.queryForList("select status from orders", String.class)).as("after the provider answered").containsOnly("PAID");
    }

    @Test
    @DisplayName("Split checkout: transaction 1 is all or nothing: if saving the order fails, no stock is reserved and the provider is never called")
    void firstTransactionIsAtomic() {
        int stockBefore = jdbc.queryForObject("select sum(stock) from product", Integer.class);
        jdbc.execute("""
                create or replace function fail_when_paid() returns trigger language plpgsql as $$
                begin
                    raise exception 'simulated failure while saving the order';
                end $$
                """);
        jdbc.execute("create trigger fail_when_paid before insert on orders for each row execute function fail_when_paid()");

        Throwable thrown = Calls.start(1, i -> () -> checkout.checkout(1)).finish().getFirst();

        assertThat(thrown).as("the checkout should fail").isNotNull();
        assertThat(jdbc.queryForObject("select sum(stock) from product", Integer.class))
                .as("stock after a checkout whose order could not be saved").isEqualTo(stockBefore);
        assertThat(provider.payments().calls()).as("payment calls for an order that was never saved").isZero();
    }

    @Test
    @DisplayName("Split checkout: the provider takes the money, then saving the answer fails: the order stays PAYMENT_PENDING, and the reconciler marks it PAID without charging twice")
    void reconcilerFinishesAnOrderWhoseSecondTransactionFailed() {
        // Any write that sets an order to PAID fails, as if the database fell over at the worst moment.
        jdbc.execute("""
                create or replace function fail_when_paid() returns trigger language plpgsql as $$
                begin
                    raise exception 'simulated failure while saving the payment';
                end $$
                """);
        jdbc.execute("create trigger fail_when_paid before insert or update on orders for each row "
                + "when (new.status = 'PAID') execute function fail_when_paid()");

        Throwable thrown = Calls.start(1, i -> () -> checkout.checkout(1)).finish().getFirst();

        assertThat(provider.paymentsTaken()).as("payments the provider took").hasSize(1);
        List<Map<String, Object>> orders = jdbc.queryForList("select status, payment_id from orders");
        assertThat(orders).as("orders after the failure: the money moved, so the order must still be there").hasSize(1);
        assertThat(orders.getFirst().get("status")).isEqualTo("PAYMENT_PENDING");
        assertThat(thrown).as("what the checkout threw").isInstanceOf(PaymentPendingException.class);

        jdbc.execute("drop trigger fail_when_paid on orders");
        int paid = reconciler.reconcile(Duration.ZERO);

        assertThat(paid).as("orders the reconciler marked PAID").isEqualTo(1);
        Map<String, Object> order = jdbc.queryForMap("select status, payment_id from orders");
        assertThat(order.get("status")).isEqualTo("PAID");
        assertThat(order.get("payment_id")).isEqualTo(provider.paymentsTaken().getFirst().paymentId());
        assertThat(provider.paymentsTaken()).as("payments taken after reconciling: still one").hasSize(1);
        assertThat(provider.replays()).as("calls the provider answered from its idempotency store").isEqualTo(1);
    }
}
