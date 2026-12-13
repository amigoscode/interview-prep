package com.amigoscode.errors.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * The body of POST /api/orders. @Valid on address and on the list elements tells the validator to
 * go inside them and check their rules too. Without it, only the rules written here are checked.
 */
public record OrderRequest(
        @NotBlank String customer,
        @NotBlank @Size(max = 20) String reference,
        @NotNull @Valid Address address,
        @NotEmpty List<@NotNull @Valid OrderLine> lines) {
}
