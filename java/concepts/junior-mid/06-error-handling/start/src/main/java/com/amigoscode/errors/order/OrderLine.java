package com.amigoscode.errors.order;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** One line of an order, as the client sends it and sees it. */
public record OrderLine(
        @NotNull Product product,
        @Positive int quantity) {
}
