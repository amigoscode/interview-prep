package com.amigoscode.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amigoscode.errors.support.UnitApi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests for the rules on OrderRequest, through the controller. No Spring context, no database. */
@Tag("task4")
class ValidationTest {

    private final UnitApi api = new UnitApi();

    @Test
    @DisplayName("Validation (unit): a blank customer is a 400 that names the field \"customer\"")
    void blankCustomerIsRejected() throws Exception {
        api.post("/api/orders", UnitApi.VALID_ORDER.replace("Nina Patel", "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("customer"))
                .andExpect(jsonPath("$.errors[0].message").isNotEmpty());

        assertThat(api.orders.size()).as("orders stored").isEqualTo(3);
    }

    @Test
    @DisplayName("Validation (unit): a line with no product is a 400 that names \"lines[0].product\", not a 500")
    void lineWithoutProductIsRejected() throws Exception {
        api.post("/api/orders", UnitApi.VALID_ORDER.replace("\"product\": \"MOUSE\", ", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].product"));

        assertThat(api.orders.size()).as("orders stored").isEqualTo(3);
    }

    @Test
    @DisplayName("Validation (unit): a valid order is still accepted")
    void validOrderIsAccepted() throws Exception {
        api.post("/api/orders", UnitApi.VALID_ORDER).andExpect(status().is2xxSuccessful());

        assertThat(api.orders.size()).as("orders stored").isEqualTo(4);
    }
}
