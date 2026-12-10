package com.amigoscode.interview.review;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** What a client may send. No id, no book, no createdAt: the server sets those. */
public record ReviewRequest(
        @NotBlank @Size(max = 100) String reviewerName,
        @Size(max = 2000) String content,
        @NotNull @Min(1) @Max(5) Integer rating) {
}
