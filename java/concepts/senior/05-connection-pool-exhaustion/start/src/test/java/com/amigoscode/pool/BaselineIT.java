package com.amigoscode.pool;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.pool.support.IntegrationTest;
import com.amigoscode.pool.support.Requests;
import com.amigoscode.pool.support.Requests.Reply;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The shop with a healthy provider. Passes from the start and must stay green through every task. */
@Tag("baseline")
class BaselineIT extends IntegrationTest {

    @Test
    @DisplayName("The product list answers with all 5 products")
    void productList() {
        Reply reply = Requests.get(port, "/api/products");

        assertThat(reply.status()).as(reply.body()).isEqualTo(200);
        assertThat(reply.body()).contains("Mechanical keyboard", "USB-C cable", "27 inch monitor", "Laptop stand", "Webcam");
    }

    @Test
    @DisplayName("A checkout with a healthy provider answers 201, takes one payment, and saves the order as PAID with the provider's payment id")
    void checkoutWithAHealthyProvider() {
        int stockBefore = jdbc.queryForObject("select sum(stock) from product", Integer.class);

        Reply reply = Requests.post(port, "/api/carts/1/checkout");

        assertThat(reply.status()).as(reply.body()).isEqualTo(201);
        assertThat(provider.paymentsTaken()).as("payments the provider took").hasSize(1);
        Map<String, Object> order = jdbc.queryForMap("select status, payment_id, total_cents from orders");
        assertThat(order.get("status")).isEqualTo("PAID");
        assertThat(order.get("payment_id")).isEqualTo(provider.paymentsTaken().getFirst().paymentId());
        assertThat(((Number) order.get("total_cents")).longValue()).isEqualTo(provider.paymentsTaken().getFirst().amountCents());
        int stockAfter = jdbc.queryForObject("select sum(stock) from product", Integer.class);
        assertThat(stockBefore - stockAfter).as("units taken out of stock (cart 1 holds 1 + 2 + 3)").isEqualTo(6);
    }

    @Test
    @DisplayName("/actuator/health is UP, and so is its database check")
    void healthIsUp() {
        Reply reply = Requests.get(port, "/actuator/health");

        assertThat(reply.status()).as(reply.body()).isEqualTo(200);
        assertThat(Requests.field(reply.body(), "/components/db/status")).as("the db check in " + reply.body()).isEqualTo("UP");
    }

    @Test
    @DisplayName("The low-stock report lists the products below the threshold")
    void lowStockReport() {
        jdbc.update("update product set stock = 7 where id = 2");
        try {
            Reply reply = Requests.get(port, "/api/reports/low-stock?below=10&limit=5");

            assertThat(reply.status()).as(reply.body()).isEqualTo(200);
            assertThat(reply.body()).isEqualTo("[{\"productId\":2,\"name\":\"USB-C cable\",\"stock\":7}]");
        } finally {
            jdbc.update("update product set stock = 1000000 where id = 2");
        }
    }
}
