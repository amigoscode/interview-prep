package com.amigoscode.resilience.catalogue;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/catalogue: the product list. It needs nothing from the provider, so it should keep
 * working whatever the provider does. Whether it does is the question of Tasks 1 and 5.
 */
@RestController
public class CatalogueController {

    public record Product(String sku, String name) {
    }

    private static final List<Product> PRODUCTS = List.of(
            new Product("sku-1", "Wireless headphones"),
            new Product("sku-2", "Espresso machine"),
            new Product("sku-3", "Phone case"));

    @GetMapping("/api/catalogue")
    public List<Product> catalogue() {
        return PRODUCTS;
    }
}
