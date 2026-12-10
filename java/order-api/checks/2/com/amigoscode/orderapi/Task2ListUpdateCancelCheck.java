package com.amigoscode.orderapi;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.amigoscode.orderapi.CheckOrderJson.newCustomer;
import static com.amigoscode.orderapi.CheckOrderJson.order;
import static com.amigoscode.orderapi.CheckOrderJson.orderWithItems;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Task 2: List, Update, Cancel. Run with: ./mvnw test -Dcheck=2 */
@SpringBootTest(properties = "orders.rate-limit.capacity=10000")
@AutoConfigureMockMvc
@Import(CheckClockConfig.class)
class Task2ListUpdateCancelCheck {

    static final String CALZONE = """
            { "items": [ { "name": "Calzone", "quantity": 1, "priceCents": 1100 } ] }
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    CheckClock clock;

    String create(String body) throws Exception {
        MvcResult result = mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    List<String> idsOnPage(String customer, int page, int size) throws Exception {
        String json = mvc.perform(get("/orders").param("customerId", customer)
                        .param("page", String.valueOf(page)).param("size", String.valueOf(size)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.orders[*].id");
    }

    @Test
    void listsOnlyTheCustomersOrdersPaginated() throws Exception {
        String customer = newCustomer();
        for (int i = 0; i < 5; i++) create(order(customer));
        create(order(newCustomer())); // someone else's

        Set<String> seen = new HashSet<>();
        for (int page = 0; page < 3; page++) {
            MvcResult result = mvc.perform(get("/orders").param("customerId", customer)
                            .param("page", String.valueOf(page)).param("size", "2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(page))
                    .andExpect(jsonPath("$.size").value(2))
                    .andExpect(jsonPath("$.totalElements").value(5))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.orders", hasSize(page < 2 ? 2 : 1)))
                    .andReturn();
            List<String> ids = JsonPath.read(result.getResponse().getContentAsString(), "$.orders[*].id");
            seen.addAll(ids);
        }
        assertThat(seen).hasSize(5); // pages do not overlap
    }

    @Test
    void pageBeyondTheEndIsEmptyNotAnError() throws Exception {
        String customer = newCustomer();
        create(order(customer));
        mvc.perform(get("/orders").param("customerId", customer).param("page", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void customerWithNoOrdersGetsAnEmptyPage() throws Exception {
        mvc.perform(get("/orders").param("customerId", newCustomer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders", hasSize(0)))
                .andExpect(jsonPath("$.totalPages").value(0));
    }

    @Test
    void listingWithoutCustomerIdOrWithBadPagingIs400() throws Exception {
        mvc.perform(get("/orders")).andExpect(status().isBadRequest());
        mvc.perform(get("/orders").param("customerId", " ")).andExpect(status().isBadRequest());
        mvc.perform(get("/orders").param("customerId", "c").param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/orders").param("customerId", "c").param("size", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/orders").param("customerId", "c").param("size", "101")).andExpect(status().isBadRequest());
    }

    @Test
    void pagingBoundariesAreAccepted() throws Exception {
        mvc.perform(get("/orders").param("customerId", "c").param("page", "0").param("size", "1"))
                .andExpect(status().isOk());
        mvc.perform(get("/orders").param("customerId", "c").param("size", "100"))
                .andExpect(status().isOk());
    }

    @Test
    void updatesItemsAndRecomputesTheTotal() throws Exception {
        String id = create(order(newCustomer()));
        mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content(CALZONE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.totalCents").value(1100));
        mvc.perform(get("/orders/{id}", id)).andExpect(jsonPath("$.totalCents").value(1100));
    }

    @Test
    void cancelsAnOrderAndCancellingAgainIsHarmless() throws Exception {
        String id = create(order(newCustomer()));
        mvc.perform(post("/orders/{id}/cancel", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/orders/{id}/cancel", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(get("/orders/{id}", id)).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void updatingACancelledOrderIs409() throws Exception {
        String id = create(order(newCustomer()));
        mvc.perform(post("/orders/{id}/cancel", id)).andExpect(status().isOk());
        mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content(CALZONE))
                .andExpect(status().isConflict());
    }

    @Test
    void updatingOrCancellingAnUnknownOrderIs404() throws Exception {
        String unknown = "00000000-0000-0000-0000-000000000000";
        mvc.perform(put("/orders/{id}", unknown).contentType(MediaType.APPLICATION_JSON).content(CALZONE))
                .andExpect(status().isNotFound());
        mvc.perform(post("/orders/{id}/cancel", unknown)).andExpect(status().isNotFound());
    }

    @Test
    void listsNewestFirstWithPagingMaths() throws Exception {
        String alice = newCustomer();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(create(order(alice)));
            clock.advance(Duration.ofSeconds(1));
        }
        create(order(newCustomer()));

        mvc.perform(get("/orders").param("customerId", alice).param("page", "0").param("size", "2"))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3));
        assertThat(idsOnPage(alice, 0, 2)).containsExactly(ids.get(4), ids.get(3));
        assertThat(idsOnPage(alice, 2, 2)).containsExactly(ids.get(0));
        assertThat(idsOnPage(alice, 3, 2)).isEmpty();
        assertThat(idsOnPage(alice, Integer.MAX_VALUE, 100)).isEmpty(); // page * size must not overflow
    }

    /**
     * The clock does not move, so all five share one createdAt. The id breaks the tie, so every call
     * lists them in the same order and page 2 never repeats an order from page 1. Sorting the ids as
     * UUIDs or as text both count.
     */
    @Test
    void ordersPlacedAtTheSameInstantAreListedInIdOrder() throws Exception {
        String alice = newCustomer();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(create(order(alice)));
        }
        List<String> byUuid = ids.stream().sorted(Comparator.comparing(UUID::fromString)).toList();
        List<String> byText = ids.stream().sorted().toList();

        assertThat(idsOnPage(alice, 0, 5)).isIn(byUuid, byText);
        List<String> paged = new ArrayList<>(idsOnPage(alice, 0, 2));
        paged.addAll(idsOnPage(alice, 1, 2));
        paged.addAll(idsOnPage(alice, 2, 2));
        assertThat(paged).isEqualTo(idsOnPage(alice, 0, 5));
    }

    /** Either the update landed first and the cancel kept it, or the cancel won and the update got a 409. */
    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void anUpdateRacingACancelNeverChangesACancelledOrder() throws Exception {
        String salad = """
                { "items": [ { "name": "Salad", "quantity": 3, "priceCents": 700 } ] }
                """;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 200; round++) {
                String id = create(orderWithItems(newCustomer(), """
                        [ { "name": "Pizza", "quantity": 1, "priceCents": 950 } ]"""));

                CountDownLatch start = new CountDownLatch(1);
                Future<MockHttpServletResponse> updated = pool.submit(() -> {
                    start.await();
                    return mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content(salad))
                            .andReturn().getResponse();
                });
                Future<MockHttpServletResponse> cancelled = pool.submit(() -> {
                    start.await();
                    return mvc.perform(post("/orders/{id}/cancel", id)).andReturn().getResponse();
                });
                start.countDown();
                int updateStatus = updated.get().getStatus();
                MockHttpServletResponse cancel = cancelled.get();

                assertThat(updateStatus).as("round %d: PUT status", round).isIn(200, 409);
                assertThat(cancel.getStatus()).as("round %d: cancel status", round).isEqualTo(200);
                boolean updateWon = updateStatus == 200;

                String finalJson = mvc.perform(get("/orders/{id}", id)).andReturn().getResponse().getContentAsString();
                assertThat(JsonPath.<String>read(finalJson, "$.status")).as("round %d", round).isEqualTo("CANCELLED");
                assertThat(JsonPath.<Integer>read(finalJson, "$.totalCents")).as("round %d", round)
                        .isEqualTo(updateWon ? 2100 : 950);
                assertThat(cancel.getContentAsString()).as("round %d: the cancel returned the final order", round)
                        .isEqualTo(finalJson);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void changingItemsRecomputesTheTotalAndKeepsIdentity() throws Exception {
        String customer = newCustomer();
        MvcResult created = mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(order(customer)))
                .andExpect(status().isCreated())
                .andReturn();
        String json = created.getResponse().getContentAsString();
        String id = JsonPath.read(json, "$.id");
        String createdAt = JsonPath.read(json, "$.createdAt");

        clock.advance(Duration.ofMinutes(5));
        mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content("""
                        { "items": [ { "name": "Salad", "quantity": 3, "priceCents": 700 } ] }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.customerId").value(customer))
                .andExpect(jsonPath("$.restaurantId").value("rest-42"))
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.createdAt").value(createdAt))
                .andExpect(jsonPath("$.totalCents").value(2100));
    }

    @Test
    void cancelledOrderCannotBeChangedButCanBeCancelledAgain() throws Exception {
        String id = create(order(newCustomer()));
        String first = mvc.perform(post("/orders/{id}/cancel", id)).andReturn().getResponse().getContentAsString();
        String again = mvc.perform(post("/orders/{id}/cancel", id))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(again).isEqualTo(first);

        mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content(CALZONE))
                .andExpect(status().isConflict());
        mvc.perform(get("/orders/{id}", id))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.items[0].name").value("Margherita"))
                .andExpect(jsonPath("$.totalCents").value(2150));
    }
}
