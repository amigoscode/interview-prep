package com.foodtakeway.order.api;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

/** The body of POST /order. A record: private final fields, accessors, equals/hashCode, toString. */
public record OrderRequest(
        @NotBlank @Email String userEmail,
        @NotNull @Positive BigDecimal amount) {
}
