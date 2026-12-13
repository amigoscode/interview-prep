package com.amigoscode.equality.order;

/** What the customer asked for: this many of this SKU. */
public record OrderLine(String sku, int quantity) {
}
