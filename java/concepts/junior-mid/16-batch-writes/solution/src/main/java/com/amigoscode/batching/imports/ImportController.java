package com.amigoscode.batching.imports;

import java.io.Reader;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The supplier's feed arrives as CSV in the request body (see ProductCsv for the format).
 *
 * <pre>
 * POST /api/imports/products?strategy=batched   new products: one-by-one | batched | jdbc | copy
 * PUT  /api/imports/products                    same SKUs again: new prices and new stock
 * POST /api/imports/prices                      one price change per row, into the price history
 * </pre>
 */
@RestController
@RequestMapping("/api/imports")
public class ImportController {

    public record ImportResponse(String strategy, long rows) {
    }

    private final ImportService imports;

    public ImportController(ImportService imports) {
        this.imports = imports;
    }

    @PostMapping(path = "/products", consumes = "text/csv")
    public ImportResponse importProducts(@RequestParam(defaultValue = "batched") String strategy, Reader body) {
        ImportStrategy chosen = ImportStrategy.from(strategy);
        return new ImportResponse(chosen.label(), imports.importProducts(chosen, ProductCsv.read(body)));
    }

    @PutMapping(path = "/products", consumes = "text/csv")
    public ImportResponse updateProducts(Reader body) {
        return new ImportResponse("update", imports.updateProducts(ProductCsv.read(body).toList()));
    }

    @PostMapping(path = "/prices", consumes = "text/csv")
    public ImportResponse recordPrices(Reader body) {
        return new ImportResponse("price-history", imports.recordPrices(ProductCsv.read(body).toList()));
    }
}
