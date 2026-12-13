package com.amigoscode.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amigoscode.errors.support.UnitApi;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Unit test: InMemoryOrders refuses a second PO-1001 with a DataIntegrityViolationException, as the
 * real repository does. No Spring context, no database.
 */
@Tag("task5")
class DuplicateReferenceTest {

    private final UnitApi api = new UnitApi();

    @Test
    @DisplayName("Duplicate (unit): a DataIntegrityViolationException for the reference becomes a 409 that names it")
    void duplicateReferenceIsConflict() throws Exception {
        api.post("/api/orders", UnitApi.VALID_ORDER.replace("PO-2001", "PO-1001"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(Matchers.containsString("PO-1001")))
                .andExpect(jsonPath("$.detail").value(Matchers.not(Matchers.containsString("insert into"))));

        assertThat(api.orders.size()).as("orders stored").isEqualTo(3);
    }
}
