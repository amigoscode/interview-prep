package com.amigoscode.orderapi;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static com.amigoscode.orderapi.CheckOrderJson.newCustomer;
import static com.amigoscode.orderapi.CheckOrderJson.order;
import static com.amigoscode.orderapi.CheckOrderJson.orderWithItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Task 3: Validation and Error Bodies. Run with: ./mvnw test -Dcheck=3
 *
 * A 400 for invalid input is a ProblemDetail with an "errors" object: one entry per invalid field,
 * keyed by its path ("customerId", "items", "items[0]", "items[0].quantity", or a parameter name
 * such as "size").
 */
@SpringBootTest(properties = "orders.rate-limit.capacity=10000")
@AutoConfigureMockMvc
@Import(CheckClockConfig.class)
class Task3ValidationCheck {

    @Autowired
    MockMvc mvc;

    String create(String body) throws Exception {
        MvcResult result = mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    void expectInvalid(String body, String field) throws Exception {
        mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.errors['" + field + "']").isNotEmpty());
    }

    @Test
    void emptyOrMissingItemsAreRejected() throws Exception {
        expectInvalid(orderWithItems(newCustomer(), "[]"), "items");
        expectInvalid("""
                { "customerId": "c", "restaurantId": "r" }
                """, "items");
    }

    @Test
    void quantityMustBeBetween1And50() throws Exception {
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "Pizza", "quantity": 0, "priceCents": 900 } ]"""), "items[0].quantity");
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "Pizza", "quantity": 51, "priceCents": 900 } ]"""), "items[0].quantity");
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "Pizza", "priceCents": 900 } ]"""), "items[0].quantity");
    }

    @Test
    void missingPriceAndNullItemsAreErrorsNotZeros() throws Exception {
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "Pizza", "quantity": 1 } ]"""), "items[0].priceCents");
        expectInvalid(orderWithItems(newCustomer(), "[ null ]"), "items[0]");
    }

    @Test
    void boundaryQuantitiesAreAccepted() throws Exception {
        create(orderWithItems(newCustomer(), """
                [ { "name": "Pizza", "quantity": 1, "priceCents": 900 },
                  { "name": "Water", "quantity": 50, "priceCents": 100 } ]"""));
    }

    @Test
    void priceMustBePositive() throws Exception {
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "Pizza", "quantity": 1, "priceCents": 0 } ]"""), "items[0].priceCents");
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "Pizza", "quantity": 1, "priceCents": -5 } ]"""), "items[0].priceCents");
    }

    @Test
    void priceHasACeilingSoTheTotalCannotOverflow() throws Exception {
        // Without the ceiling, this one overflows the total and the client gets a 500.
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "Gold", "quantity": 2, "priceCents": 9223372036854775807 } ]"""), "items[0].priceCents");
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "Caviar", "quantity": 1, "priceCents": 1000001 } ]"""), "items[0].priceCents");
        create(orderWithItems(newCustomer(), """
                [ { "name": "Caviar", "quantity": 50, "priceCents": 1000000 } ]"""));
    }

    @Test
    void fractionsAreRejectedNotRoundedDown() throws Exception {
        for (String item : List.of(
                "{ \"name\": \"Pizza\", \"quantity\": 1.5, \"priceCents\": 900 }",
                "{ \"name\": \"Pizza\", \"quantity\": 1, \"priceCents\": 9.99 }")) {
            mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON)
                            .content(orderWithItems(newCustomer(), "[" + item + "]")))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
    }

    @Test
    void everyInvalidFieldIsNamedInOneResponse() throws Exception {
        mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(orderWithItems(" ", """
                        [ { "name": "", "quantity": 0, "priceCents": 0 } ]""")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.customerId").isNotEmpty())
                .andExpect(jsonPath("$.errors['items[0].name']").isNotEmpty())
                .andExpect(jsonPath("$.errors['items[0].quantity']").isNotEmpty())
                .andExpect(jsonPath("$.errors['items[0].priceCents']").isNotEmpty());
    }

    @Test
    void namesAndIdsMustNotBeBlank() throws Exception {
        expectInvalid(orderWithItems(" ", """
                [ { "name": "Pizza", "quantity": 1, "priceCents": 900 } ]"""), "customerId");
        expectInvalid(orderWithItems(newCustomer(), """
                [ { "name": "", "quantity": 1, "priceCents": 900 } ]"""), "items[0].name");
        expectInvalid("""
                { "customerId": "c", "items": [ { "name": "Pizza", "quantity": 1, "priceCents": 900 } ] }
                """, "restaurantId");
        expectInvalid("""
                { "customerId": "c", "restaurantId": " ", "items": [ { "name": "Pizza", "quantity": 1, "priceCents": 900 } ] }
                """, "restaurantId");
    }

    @Test
    void updateIsValidatedToo() throws Exception {
        String id = create(order(newCustomer()));
        mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content("{ \"items\": [] }"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.items").isNotEmpty());
        mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content("""
                        { "items": [ { "name": "Calzone", "quantity": 0, "priceCents": 1100 } ] }
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors['items[0].quantity']").isNotEmpty());
        mvc.perform(get("/orders/{id}", id)).andExpect(jsonPath("$.totalCents").value(2150));
    }

    @Test
    void badPagingNamesTheOffendingParameter() throws Exception {
        mvc.perform(get("/orders").param("customerId", "c").param("size", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.size").isNotEmpty());
    }

    @Test
    void notFoundIsAProblemDetail() throws Exception {
        mvc.perform(get("/orders/{id}", "00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/orders/00000000-0000-0000-0000-000000000000"));
    }

    @Test
    void conflictIsAProblemDetail() throws Exception {
        String id = create(order(newCustomer()));
        mvc.perform(post("/orders/{id}/cancel", id));
        mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "items": [ { "name": "Calzone", "quantity": 1, "priceCents": 1100 } ] }
                                """))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void malformedJsonAndBadIdsAreProblemDetails() throws Exception {
        mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content("{ not json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(get("/orders/{id}", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
