package com.amigoscode.observability.orders;

import java.math.BigDecimal;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Works out the price of an order line. OrderService runs it on the pricing pool. */
@Service
public class PricingService {

    private static final Logger log = LoggerFactory.getLogger(PricingService.class);

    private static final Map<String, BigDecimal> PRICES = Map.of(
            "keyboard", new BigDecimal("29.99"),
            "mouse", new BigDecimal("19.99"),
            "monitor", new BigDecimal("189.00"),
            "headset", new BigDecimal("49.50"),
            "webcam", new BigDecimal("39.90"));

    public BigDecimal price(String sku, int quantity) {
        BigDecimal unit = PRICES.get(sku);
        if (unit == null) {
            log.warn("Unknown product {}", sku);
            throw new IllegalArgumentException("Unknown product: " + sku);
        }
        BigDecimal total = unit.multiply(BigDecimal.valueOf(quantity));
        log.info("Priced {} x {} at {}", quantity, sku, total);
        return total;
    }

    public static boolean sells(String sku) {
        return PRICES.containsKey(sku);
    }

    public static java.util.List<String> skus() {
        return PRICES.keySet().stream().sorted().toList();
    }
}
