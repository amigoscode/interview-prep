package com.amigoscode.caching.product;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/products")
public class ProductController {

    public record PriceChange(BigDecimal price) {
    }

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping("/{id}")
    public ProductView product(@PathVariable long id) {
        return productService.findById(id);
    }

    /** The basket page: GET /api/products?ids=1,2,3 returns the products in the order asked for. */
    @GetMapping(params = "ids")
    public List<ProductView> basket(@RequestParam List<Long> ids) {
        if (ids.isEmpty() || ids.size() > 50) {
            throw new InvalidRequestException("ids must list 1 to 50 product ids");
        }
        // Each call goes through the Spring proxy of ProductService, so each one can hit the cache.
        return ids.stream().map(productService::findById).toList();
    }

    @PutMapping("/{id}/price")
    public ProductView changePrice(@PathVariable long id, @RequestBody PriceChange change) {
        if (change == null || change.price() == null || change.price().signum() <= 0) {
            throw new InvalidRequestException("price must be greater than 0");
        }
        return productService.changePrice(id, change.price());
    }
}
