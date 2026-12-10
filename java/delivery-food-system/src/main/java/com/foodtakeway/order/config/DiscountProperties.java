package com.foodtakeway.order.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;

/**
 * orders.discount.threshold: orders strictly above this amount get the discount (default 100).
 * orders.discount.percentage: how much comes off, 0 to 100 (default 10).
 */
@Validated
@ConfigurationProperties("orders.discount")
public record DiscountProperties(
        @NotNull @DecimalMin("0") BigDecimal threshold,
        @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal percentage) {
}
