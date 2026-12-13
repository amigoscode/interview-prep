package com.amigoscode.errors.order;

import jakarta.validation.constraints.NotBlank;

/** Where the order goes. Part of an OrderRequest and of an OrderResponse. */
public record Address(
        @NotBlank String street,
        @NotBlank String city,
        @NotBlank String postcode) {
}
