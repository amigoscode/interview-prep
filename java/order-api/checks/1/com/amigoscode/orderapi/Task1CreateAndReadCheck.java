package com.amigoscode.orderapi;

import com.amigoscode.orderapi.order.CreateOrderRequest;
import com.amigoscode.orderapi.order.Order;
import com.amigoscode.orderapi.order.OrderItem;
import com.amigoscode.orderapi.order.OrderItemRequest;
import com.amigoscode.orderapi.order.OrderService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.amigoscode.orderapi.CheckOrderJson.newCustomer;
import static com.amigoscode.orderapi.CheckOrderJson.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Task 1: Create and Read an Order. Run with: ./mvnw test -Dcheck=1 */
@SpringBootTest(properties = "orders.rate-limit.capacity=10000")
@AutoConfigureMockMvc
@Import(CheckClockConfig.class)
class Task1CreateAndReadCheck {

    @Autowired
    MockMvc mvc;

    @Autowired
    CheckClock clock;

    @Autowired
    OrderService orders;

    String create(String body) throws Exception {
        MvcResult result = mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    @Test
    void createsAnOrderAndReadsItBack() throws Exception {
        String customer = newCustomer();
        MvcResult created = mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(order(customer)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.totalCents").value(2150))
                .andExpect(jsonPath("$.customerId").value(customer))
                .andExpect(jsonPath("$.restaurantId").value("rest-42"))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andReturn();
        String id = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        assertThat(created.getResponse().getHeader("Location")).endsWith("/orders/" + id);

        mvc.perform(get("/orders/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.totalCents").value(2150))
                .andExpect(jsonPath("$.items[0].name").value("Margherita"))
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].priceCents").value(950));
    }

    @Test
    void totalIsComputedByTheServerAndAnyClientTotalIsIgnored() throws Exception {
        String body = """
                { "customerId": "%s", "restaurantId": "rest-42", "totalCents": 1,
                  "items": [ { "name": "Burger", "quantity": 3, "priceCents": 1299 } ] }
                """.formatted(newCustomer());
        mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalCents").value(3897));
    }

    @Test
    void eachOrderGetsItsOwnId() throws Exception {
        String customer = newCustomer();
        assertThat(create(order(customer))).isNotEqualTo(create(order(customer)));
    }

    @Test
    void unknownOrderIs404() throws Exception {
        mvc.perform(get("/orders/{id}", "00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound());
    }

    @Test
    void locationHeaderPointsAtTheNewOrder() throws Exception {
        mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(order(newCustomer())))
                .andExpect(header().string("Location", matchesPattern(".*/orders/[0-9a-f-]{36}")));
    }

    /** A store that hands back any order it has would pass the all-zeros id test; this one would not. */
    @Test
    void anIdThatWasNeverCreatedIs404EvenWhenOtherOrdersExist() throws Exception {
        create(order(newCustomer()));
        mvc.perform(get("/orders/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    /** createdAt comes from the injected Clock, so tests (and the listing in Task 2) can control it. */
    @Test
    void newOrderIsCreatedWithAComputedTotalAtTheClocksTime() throws Exception {
        Instant now = clock.instant();
        MvcResult created = mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(order(newCustomer())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.totalCents").value(2150))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andReturn();
        String createdAt = JsonPath.read(created.getResponse().getContentAsString(), "$.createdAt");
        assertThat(Instant.parse(createdAt)).isEqualTo(now);
    }

    /** Nothing a caller does to its own list, or to the list it gets back, changes the stored order. */
    @Test
    void itemsCannotBeChangedFromOutside() {
        List<OrderItemRequest> items = new ArrayList<>(List.of(new OrderItemRequest("Pizza", 1, 950L)));
        Order placed = orders.place(new CreateOrderRequest(newCustomer(), "rest-42", items));
        items.add(new OrderItemRequest("Free lunch", 1, 1L));
        try {
            placed.items().add(new OrderItem("x", 1, 1));
        } catch (UnsupportedOperationException readOnly) {
            // a read-only list is one good answer
        }
        Order stored = orders.get(placed.id());
        assertThat(stored.items()).hasSize(1);
        assertThat(stored.totalCents()).isEqualTo(950);
    }

    /** 50 x (Long.MAX_VALUE / 10) does not fit in a long. Plain * wraps around to a wrong total. */
    @Test
    void overflowingTotalFailsLoudlyInsteadOfWrappingAround() {
        String customer = newCustomer();
        orders.place(new CreateOrderRequest(customer, "rest-42", List.of(new OrderItemRequest("Pizza", 1, 950L))));

        CreateOrderRequest huge = new CreateOrderRequest(customer, "rest-42",
                List.of(new OrderItemRequest("Gold", 50, Long.MAX_VALUE / 10)));
        assertThatThrownBy(() -> orders.place(huge)).isInstanceOf(RuntimeException.class);
    }
}
