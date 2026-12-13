package com.amigoscode.pool.product;

import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The product list. It has nothing to do with checkout and never calls the provider: one quick
 * query. It still needs a connection from the same pool. Nothing to change here.
 */
@RestController
public class ProductController {

    public record ProductView(long id, String name, long priceCents, int stock) {
    }

    private final ProductRepository products;

    public ProductController(ProductRepository products) {
        this.products = products;
    }

    @GetMapping("/api/products")
    public List<ProductView> products() {
        return products.findAll(Sort.by("id")).stream()
                .map(p -> new ProductView(p.getId(), p.getName(), p.getPriceCents(), p.getStock()))
                .toList();
    }
}
