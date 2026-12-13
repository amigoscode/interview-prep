package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amigoscode.batching.imports.ImportController;
import com.amigoscode.batching.imports.ImportService;
import com.amigoscode.batching.imports.ImportStrategy;
import com.amigoscode.batching.product.ProductRow;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Unit tests for the HTTP contract: no Spring context, no database, ImportService is a stub. They
 * pass from the start and must keep passing whatever you change behind the controller.
 */
@Tag("baseline")
class ImportControllerTest {

    private static final String CSV = "sku,name,price\nSKU-1,Mug,7.50\nSKU-2,Kettle,24.00\n";

    @Test
    @DisplayName("HTTP: POST /api/imports/products reads the CSV row by row and returns how many rows were imported")
    void importReturnsTheRowCount() throws Exception {
        List<ProductRow> received = new ArrayList<>();
        ImportStrategy[] strategy = new ImportStrategy[1];

        api((chosen, rows) -> {
            strategy[0] = chosen;
            rows.forEach(received::add);
            return received.size();
        }).perform(post("/api/imports/products?strategy=copy").contentType("text/csv").content(CSV))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("copy"))
                .andExpect(jsonPath("$.rows").value(2));

        assertThat(strategy[0]).isEqualTo(ImportStrategy.COPY);
        assertThat(received).extracting(ProductRow::sku).containsExactly("SKU-1", "SKU-2");
    }

    @Test
    @DisplayName("HTTP: an unknown strategy returns 400 UNKNOWN_STRATEGY")
    void unknownStrategy() throws Exception {
        api((chosen, rows) -> 0).perform(post("/api/imports/products?strategy=faster").contentType("text/csv").content(CSV))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_STRATEGY"));
    }

    @Test
    @DisplayName("HTTP: a row that cannot be read returns 400 BAD_CSV with its line number")
    void badRow() throws Exception {
        api((chosen, rows) -> {
            rows.forEach(row -> { });
            return 0;
        }).perform(post("/api/imports/products").contentType("text/csv").content(CSV + "SKU-3,Lamp,cheap\n"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_CSV"))
                .andExpect(jsonPath("$.line").value(4));
    }

    @Test
    @DisplayName("HTTP: a row the database refuses returns 422 IMPORT_REJECTED")
    void rejectedRow() throws Exception {
        api((chosen, rows) -> {
            throw new DataIntegrityViolationException("new row violates check constraint \"product_price_check\"");
        }).perform(post("/api/imports/products").contentType("text/csv").content(CSV))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IMPORT_REJECTED"));
    }

    private interface Importer {
        long run(ImportStrategy strategy, Iterable<ProductRow> rows);
    }

    /** The controller wired to an ImportService whose importProducts does whatever the test says. */
    private static MockMvc api(Importer importer) {
        ImportService stub = new ImportService(null, null, null) {
            @Override
            public long importProducts(ImportStrategy strategy, Iterable<ProductRow> rows) {
                return importer.run(strategy, rows);
            }
        };
        return MockMvcBuilders.standaloneSetup(new ImportController(stub))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }
}
