package com.amigoscode.resilience.pricing;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/prices")
public class PriceController {

    private final PriceService prices;

    public PriceController(PriceService prices) {
        this.prices = prices;
    }

    /** GET /api/prices/sku-1: the price to show on the product page. Asks the provider every time. */
    @GetMapping("/{sku}")
    public Price price(@PathVariable String sku) {
        return prices.price(sku);
    }
}
