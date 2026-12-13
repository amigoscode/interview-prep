package com.amigoscode.errors;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.errors.support.Api;
import com.amigoscode.errors.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** What works from the first minute. Whatever you change, these must stay green. */
@Tag("baseline")
class BaselineIT extends IntegrationTest {

    @Test
    @DisplayName("API: GET /api/orders returns all five orders")
    void listReturnsEveryOrder() {
        Api.Reply reply = api.get("/api/orders");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.json().size()).as("orders in the list").isEqualTo(5);
    }

    @Test
    @DisplayName("API: GET /api/orders?status=PAID returns only the two paid orders")
    void listFiltersByStatus() {
        Api.Reply reply = api.get("/api/orders?status=PAID");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.json().size()).as("paid orders").isEqualTo(2);
        reply.json().forEach(order -> assertThat(order.path("status").asString()).isEqualTo("PAID"));
    }

    @Test
    @DisplayName("API: GET /api/orders/4 returns that order, with its address and both lines")
    void getReturnsOneOrder() {
        Api.Reply reply = api.get("/api/orders/4");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.json().path("reference").asString()).isEqualTo("PO-1004");
        assertThat(reply.json().path("address").path("city").asString()).isEqualTo("Cardiff");
        assertThat(reply.json().path("lines").size()).as("lines").isEqualTo(2);
        assertThat(reply.json().path("total").asString()).isEqualTo("450.0");
    }

    @Test
    @DisplayName("API: a valid POST answers 201 and stores a PENDING order, and the server works out the total")
    void createStoresTheOrder() {
        Api.Reply reply = api.post("/api/orders", VALID_ORDER);

        assertThat(reply.status()).isEqualTo(201);
        assertThat(orderRows()).as("order rows").isEqualTo(6);
        assertThat(statusOf(6)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select total::text from orders where id = 6", String.class))
                .as("2 x MOUSE at 20.00 + 1 x KEYBOARD at 50.00").isEqualTo("90.00");
        assertThat(jdbc.queryForObject("select count(*) from order_lines where order_id = 6", Integer.class))
                .as("lines stored").isEqualTo(2);
    }

    @Test
    @DisplayName("API: GET /api/orders/average-total?status=PAID returns 255.00")
    void averageTotalOfPaidOrders() {
        Api.Reply reply = api.get("/api/orders/average-total?status=PAID");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.json().path("orders").asInt()).isEqualTo(2);
        assertThat(reply.json().path("averageTotal").decimalValue()).isEqualByComparingTo("255.00");
    }

    @Test
    @DisplayName("API: reading orders never changes them")
    void readingChangesNothing() {
        List<Map<String, Object>> before = jdbc.queryForList("select * from orders order by id");

        api.get("/api/orders");
        api.get("/api/orders?status=PAID");
        api.get("/api/orders/1");

        assertThat(jdbc.queryForList("select * from orders order by id")).isEqualTo(before);
    }
}
