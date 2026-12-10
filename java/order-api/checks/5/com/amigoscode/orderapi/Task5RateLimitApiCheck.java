package com.amigoscode.orderapi;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;

import static com.amigoscode.orderapi.CheckOrderJson.newCustomer;
import static com.amigoscode.orderapi.CheckOrderJson.order;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Task 5 over HTTP: 3 orders at once per customer, then one more every 2 seconds. Run with:
 * ./mvnw test -Dcheck=5
 */
@SpringBootTest(properties = {"orders.rate-limit.capacity=3", "orders.rate-limit.refill-per-second=0.5"})
@AutoConfigureMockMvc
@Import(CheckClockConfig.class)
class Task5RateLimitApiCheck {

    @Autowired
    MockMvc mvc;

    @Autowired
    CheckClock clock;

    String customer;

    @BeforeEach
    void freshCustomer() {
        customer = newCustomer();
    }

    ResultActions placeOrder(String customerId) throws Exception {
        return mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(order(customerId)));
    }

    @Test
    void allowsTheBurstThenReturns429WithRetryAfter() throws Exception {
        for (int i = 0; i < 3; i++) placeOrder(customer).andExpect(status().isCreated());

        placeOrder(customer)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(429));
    }

    @Test
    void rejectedRequestsDoNotCreateOrders() throws Exception {
        for (int i = 0; i < 5; i++) placeOrder(customer);
        mvc.perform(get("/orders").param("customerId", customer))
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void allowsAgainAfterRetryAfterHasPassed() throws Exception {
        for (int i = 0; i < 3; i++) placeOrder(customer);
        placeOrder(customer).andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofSeconds(1));
        placeOrder(customer)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"));

        clock.advance(Duration.ofSeconds(1));
        placeOrder(customer).andExpect(status().isCreated());
        placeOrder(customer).andExpect(status().isTooManyRequests());
    }

    @Test
    void oneCustomerCannotStarveAnother() throws Exception {
        for (int i = 0; i < 10; i++) placeOrder(customer);
        placeOrder(newCustomer()).andExpect(status().isCreated());
    }

    @Test
    void readsAreNotRateLimited() throws Exception {
        for (int i = 0; i < 5; i++) placeOrder(customer);
        for (int i = 0; i < 10; i++) {
            mvc.perform(get("/orders").param("customerId", customer)).andExpect(status().isOk());
        }
    }

    /** Retry-After is whole seconds, rounded up: 1.999 s says 2, and 1 ms says 1, never 0. */
    @Test
    void retryAfterHeaderRoundsUpToWholeSeconds() throws Exception {
        for (int i = 0; i < 3; i++) placeOrder(customer).andExpect(status().isCreated());

        clock.advance(Duration.ofMillis(1));
        placeOrder(customer)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "2"));

        clock.advance(Duration.ofMillis(1998));
        placeOrder(customer)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"));

        clock.advance(Duration.ofSeconds(1)); // waiting what Retry-After said is always enough
        placeOrder(customer).andExpect(status().isCreated());
    }
}
