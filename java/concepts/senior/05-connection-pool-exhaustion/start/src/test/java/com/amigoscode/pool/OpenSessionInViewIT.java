package com.amigoscode.pool;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.pool.support.IntegrationTest;
import com.amigoscode.pool.support.Requests;
import com.amigoscode.pool.support.Requests.Reply;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;

/** Task 3. Over HTTP this time: a web request, with whatever Spring Boot wraps around it. */
@Tag("task3")
class OpenSessionInViewIT extends IntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    @DisplayName("Open Session in View is off: the application has no OpenEntityManagerInViewInterceptor")
    void openSessionInViewIsOff() {
        assertThat(context.getBeanNamesForType(OpenEntityManagerInViewInterceptor.class))
                .as("OpenEntityManagerInViewInterceptor beans (spring.jpa.open-in-view)").isEmpty();
    }

    @Test
    @DisplayName("OSIV: 10 checkouts over HTTP waiting for the provider hold no database connection")
    void checkoutsOverHttpHoldNoConnection() {
        provider.hang();
        Requests checkouts = Requests.start(port, 10, "POST", i -> "/api/carts/" + i + "/checkout");
        String pool;
        int active;
        try {
            waitUntil(() -> provider.payments().inProgress() + checkouts.answered() == 10);
            pool = poolState();
            active = pool().getActiveConnections();
        } finally {
            provider.releaseAll();
            checkouts.finish();
        }
        assertThat(active).as("connections held while 10 HTTP checkouts wait for the provider (pool: " + pool + ")").isZero();
    }

    @Test
    @DisplayName("OSIV: 10 shipping quotes waiting for the provider hold no database connection, and /api/products keeps answering")
    void shippingQuotesHoldNoConnection() {
        provider.hang();
        Requests quotes = Requests.start(port, 10, "GET", i -> "/api/carts/" + i + "/shipping");
        String pool;
        int active;
        List<Reply> products;
        try {
            waitUntil(() -> provider.shipping().inProgress() + quotes.answered() == 10);
            pool = poolState();
            active = pool().getActiveConnections();
            products = Requests.start(port, 10, "GET", i -> "/api/products").finish();
        } finally {
            provider.releaseAll();
            quotes.finish();
        }
        assertThat(active).as("connections held while 10 shipping quotes wait for the provider (pool: " + pool + ")").isZero();
        assertThat(Requests.unexpected(products, 200)).isEmpty();
    }

    @Test
    @DisplayName("The shipping quote still lists every item in the cart with its product name (no LazyInitializationException)")
    void shippingQuoteListsTheItems() {
        Reply reply = Requests.get(port, "/api/carts/1/shipping");

        assertThat(reply.status()).as(reply.body()).isEqualTo(200);
        // Cart 1 holds 1 x product 3, 2 x product 4 and 3 x product 5.
        assertThat(reply.body()).contains(
                "{\"product\":\"27 inch monitor\",\"quantity\":1}",
                "{\"product\":\"Laptop stand\",\"quantity\":2}",
                "{\"product\":\"Webcam\",\"quantity\":3}",
                "\"weightGrams\":9350", "\"carrier\":\"Parcelway\"");
    }

    @Test
    @DisplayName("The shipping quote reads the cart, its items and their products in one SQL statement, not one per item")
    void shippingQuoteUsesOneQuery() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        Reply reply = Requests.get(port, "/api/carts/2/shipping");

        assertThat(reply.status()).as(reply.body()).isEqualTo(200);
        assertThat(statistics.getPrepareStatementCount()).as("SQL statements Hibernate ran for one shipping quote").isLessThanOrEqualTo(1);
    }
}
