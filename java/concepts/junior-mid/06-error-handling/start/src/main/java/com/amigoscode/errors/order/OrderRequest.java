package com.amigoscode.errors.order;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * The body of POST /api/orders, with its rules. Address and OrderLine have rules of their own.
 * TODO Task 4: who checks the rules inside address and inside each line?
 */
public record OrderRequest(
        @NotBlank String customer,
        @NotBlank @Size(max = 20) String reference,
        @NotNull Address address,
        @NotEmpty List<OrderLine> lines) {
}
